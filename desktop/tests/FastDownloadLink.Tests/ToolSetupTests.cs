using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;
using Xunit;

namespace FastDownloadLink.Tests;

/// <summary>Installation in the background, and the work that depends on it.</summary>
public sealed partial class ToolchainTests
{
    private readonly List<AppException> _logged = new();

    private ToolSetup Setup(Toolchain toolchain) => new(toolchain, _logged.Add);

    private LinkAnalyzer Analyzer(Toolchain toolchain, ToolSetup setup, double seconds = 20)
    {
        var attempts = new[] { new ExtractionAttempts.Attempt(TimeSpan.FromSeconds(seconds)) };
        var info = new MediaInfoService(new YtDlpRunner(() => toolchain.Engine), new InfoJsonCache(_folder.Combine("info")), _ => attempts);
        var log = new ErrorLog(_folder.Combine("error.log"), "1", () => null);
        return new LinkAnalyzer(info, new PixeldrainClient(_server.Root, TimeSpan.FromSeconds(30)), setup, log);
    }

    private static LinkParseResult.Valid Link(string url) => (LinkParseResult.Valid)LinkParser.Parse(url, fromShare: false);

    [Fact]
    public async Task Setup_installs_everything_and_reports_a_rising_percentage()
    {
        var toolchain = Create();
        using var setup = Setup(toolchain);
        var percents = new List<int>();
        setup.Changed += () =>
        {
            lock (percents) percents.Add(setup.Percent);
        };
        Assert.Equal(ToolSetupState.Installing, setup.State);
        setup.Start();
        Assert.True(await setup.WaitForEngineAsync(default));
        await FakeTools.UntilAsync(() => setup.State == ToolSetupState.Ready);
        Assert.True(setup.Has(ToolNeeds.Engine | ToolNeeds.Ffmpeg));
        lock (percents)
        {
            Assert.Equal(percents.OrderBy(percent => percent), percents);
            Assert.Equal(99, percents.Last());
        }

        Assert.Empty(_logged);
        using var next = Setup(Create());
        Assert.Equal(ToolSetupState.Ready, next.State); // Without waiting for anything.
    }

    [Fact]
    public async Task Links_can_be_read_while_ffmpeg_is_missing()
    {
        _server.Files["ffmpeg"] = new byte[_ffmpegArchive.Length]; // Wrong content, so ffmpeg fails.
        var toolchain = Create();
        using var setup = Setup(toolchain);
        setup.Start();
        await FakeTools.UntilAsync(() => setup.State == ToolSetupState.Failed);
        Assert.Contains("SHA-256", _logged.Single().Detail!, StringComparison.Ordinal);
        Assert.True(await setup.WaitForEngineAsync(default));
        Assert.False(setup.Has(ToolNeeds.Ffmpeg));
        Assert.Null(toolchain.Current);
        var content = await Analyzer(toolchain, setup).FetchAsync(Link("https://example.com/ok"), default);
        Assert.Equal("Phim ngắn", ((LinkContent.Single)content).Info.Title);

        _server.Files["ffmpeg"] = _ffmpegArchive;
        setup.Retry();
        await FakeTools.UntilAsync(() => setup.State == ToolSetupState.Ready);
    }

    [Fact]
    public async Task A_failed_setup_ends_the_waiting()
    {
        _server.Redirects.TryRemove("ytdlp/latest", out _);
        var toolchain = Create();
        using var setup = Setup(toolchain);
        setup.Start();
        Assert.False(await setup.WaitForEngineAsync(default));
        Assert.Equal(ToolSetupState.Failed, setup.State);
        var error = await Assert.ThrowsAsync<AppException>(() => Analyzer(toolchain, setup).FetchAsync(Link("https://example.com/ok"), default));
        Assert.True(ToolsUnavailableException.IsCauseOf(error));
    }

    [Fact]
    public async Task A_full_disk_has_its_own_state()
    {
        var toolchain = new Toolchain(Root, _fetcher, Manifest(), _ => 50_000_000);
        using var setup = Setup(toolchain);
        setup.Start();
        await FakeTools.UntilAsync(() => setup.State == ToolSetupState.NoSpace);
        Assert.Empty(_server.Requests);
        Assert.False(await setup.WaitForEngineAsync(default));
    }

    [Fact]
    public async Task Waiting_can_be_cancelled()
    {
        using var setup = Setup(Create());
        using var cancel = new CancellationTokenSource();
        var waiting = setup.WaitForEngineAsync(cancel.Token);
        Assert.False(waiting.IsCompleted);
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => waiting);
    }

    [Fact]
    public async Task A_deleted_program_is_repaired_once_by_itself()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        using var setup = Setup(toolchain);
        File.Delete(toolchain.Current!.YtDlpPath);
        Assert.False(setup.Has(ToolNeeds.Engine));
        await FakeTools.UntilAsync(() => toolchain.Current != null && setup.State == ToolSetupState.Ready);

        File.Delete(toolchain.Current!.YtDlpPath);
        Assert.False(setup.Has(ToolNeeds.Engine));
        await FakeTools.UntilAsync(() => setup.State == ToolSetupState.Failed);
        setup.Retry();
        await FakeTools.UntilAsync(() => setup.State == ToolSetupState.Ready);
    }

    [Fact]
    public async Task A_program_that_does_not_start_is_found_after_a_failure()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        using var setup = Setup(toolchain);
        Assert.False(await setup.RepairIfBrokenAsync(default));
        File.WriteAllText(Path.Combine(Path.GetDirectoryName(toolchain.Current!.YtDlpPath)!, "broken.txt"), "");
        Assert.True(await setup.RepairIfBrokenAsync(default));
        await FakeTools.UntilAsync(() => toolchain.Current != null && setup.State == ToolSetupState.Ready);
        Assert.False(await setup.RepairIfBrokenAsync(default));
    }

    [Fact]
    public async Task Analysis_reports_and_logs_errors()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        using var setup = Setup(toolchain);
        var analyzer = Analyzer(toolchain, setup);
        var error = await Assert.ThrowsAsync<AppException>(() => analyzer.FetchAsync(Link("https://example.com/private"), default));
        Assert.Equal(ErrorCode.PrivateOrRemoved, error.Code);
        var log = FakeTools.ReadShared(_folder.Combine("error.log"));
        Assert.Contains("PrivateOrRemoved", log, StringComparison.Ordinal);
        Assert.DoesNotContain("secret", log, StringComparison.Ordinal);

        var late = Analyzer(toolchain, setup, seconds: 0.001);
        Assert.Equal(ErrorCode.Timeout, (await Assert.ThrowsAsync<AppException>(() => late.FetchAsync(Link("https://example.com/ok"), default))).Code);
    }

    [Fact]
    public async Task Pixeldrain_links_need_no_programs()
    {
        _server.Files["api/file/AbCd1234/info"] = Encoding.UTF8.GetBytes(SharedCases.Sample("pixeldrain-file-info.json"));
        var toolchain = Create();
        using var setup = Setup(toolchain);
        var content = await Analyzer(toolchain, setup).FetchAsync(Link("https://pixeldrain.com/u/AbCd1234"), default);
        Assert.Equal("01.01 Sample clip (A)", ((LinkContent.Single)content).Info.Title);
    }

    [Theory]
    [InlineData(Platform.Pixeldrain, "original", true, ToolNeeds.None)]
    [InlineData(Platform.Pixeldrain, "m4a", true, ToolNeeds.Ffmpeg)]
    [InlineData(Platform.Other, "original", true, ToolNeeds.Engine)]
    [InlineData(Platform.Other, "original", false, ToolNeeds.Engine | ToolNeeds.Ffmpeg)]
    [InlineData(Platform.YouTube, "720", false, ToolNeeds.Engine | ToolNeeds.Ffmpeg)]
    public void Items_wait_only_for_what_they_need(Platform platform, string choice, bool direct, ToolNeeds expected)
    {
        var item = new DownloadItem
        {
            Platform = platform,
            DirectFile = direct,
            Choice = choice switch
            {
                "original" => FormatChoice.Original,
                "m4a" => new FormatChoice.Audio(AudioContainer.M4a),
                _ => new FormatChoice.Video(720),
            },
        };
        Assert.Equal(expected, ItemDownloader.NeedsOf(item));
    }
}
