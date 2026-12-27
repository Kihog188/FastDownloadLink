using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Tools;
using Xunit;
using Attempt = FastDownloadLink.Core.Engine.ExtractionAttempts.Attempt;

namespace FastDownloadLink.Tests;

/// <summary>Which addresses and errors lead to a second attempt is covered by the shared cases.</summary>
public sealed class ExtractionAttemptsTests : IDisposable
{
    private const string Refused = "ERROR: unable to download video data: HTTP Error 403: Forbidden";

    private readonly TestFolder _folder = new();
    private readonly IReadOnlyList<Attempt> _youTube = ExtractionAttempts.ForUrl("https://www.youtube.com/watch?v=abc");
    private readonly List<Attempt> _runs = new();
    private readonly CancellationTokenSource _cancel = new();
    private readonly InfoJsonCache _cache;
    private readonly YtDlpRunner _runner = new(() => new ToolSet(FakeTools.Exe, new YtDlpToolPaths(@"C:\no\ffmpeg", @"C:\no\qjs.exe")));

    public ExtractionAttemptsTests() => _cache = new InfoJsonCache(_folder.Combine("info"));

    private string Work => _folder.Combine("work");

    private string[] ToolRuns => File.ReadAllLines(Path.Combine(Work, "runs.log"));

    public void Dispose()
    {
        _cancel.Dispose();
        _folder.Dispose();
    }

    private static string Url(string mode) => "https://youtu.be/" + mode;

    private static AppException Failure(string stderr) => new(YtDlpErrorMapper.Map(stderr), stderr);

    private Task<string> Run(IReadOnlyList<Attempt> attempts, Func<Attempt, string> run) => ExtractionAttempts.RunAsync(
        attempts,
        async attempt =>
        {
            _runs.Add(attempt);
            await Task.Yield();
            return run(attempt);
        },
        _cancel.Token);

    private Task<string> Download(string mode) => new YtDlpDownloader(_runner, _cache)
        .DownloadAsync(new YtDlpDownloadRequest(Url(mode), new FormatChoice.Video(720), Work), null, null, default);

    [Fact]
    public void The_attempt_with_the_solver_has_the_long_limit()
    {
        Assert.Equal(new[] { 30.0, 90.0 }, _youTube.Select(attempt => attempt.InfoTimeLimit.TotalSeconds));
        Assert.Equal(new[] { 30.0 }, ExtractionAttempts.ForUrl("https://example.com/1").Select(attempt => attempt.InfoTimeLimit.TotalSeconds));
    }

    [Fact]
    public void Options_are_added_before_the_url()
    {
        var tools = new YtDlpToolPaths("f", "q");
        var options = _youTube[0].Options;
        foreach (var (plain, extended) in new[]
        {
            (YtDlpArgs.Info(tools, Url("a")), YtDlpArgs.Info(tools, Url("a"), options)),
            (YtDlpArgs.Download(tools, Url("a"), FormatChoice.Original), YtDlpArgs.Download(tools, Url("a"), FormatChoice.Original, extra: options)),
        })
        {
            Assert.Equal(plain.Take(plain.Count - 2).Concat(options).Concat(new[] { "--", Url("a") }), extended);
        }
    }

    [Fact]
    public async Task A_success_is_the_only_run()
    {
        Assert.Equal("ok", await Run(_youTube, _ => "ok"));
        Assert.Equal(_youTube.Take(1), _runs);
    }

    [Fact]
    public async Task The_error_of_the_second_run_is_reported_and_there_is_no_third()
    {
        var second = Failure("ERROR: [youtube] abc: Unable to extract something else");
        var thrown = await Assert.ThrowsAsync<AppException>(() => Run(_youTube, attempt =>
            throw (attempt == _youTube[0] ? Failure("ERROR: [youtube] abc: Video unavailable") : second)));
        Assert.Same(second, thrown);
        Assert.Equal(_youTube, _runs);
    }

    [Fact]
    public async Task An_error_no_client_can_avoid_ends_at_once()
    {
        var error = Failure("ERROR: unable to write data: [Errno 28] No space left on device");
        Assert.Same(error, await Assert.ThrowsAsync<AppException>(() => Run(_youTube, _ => throw error)));
        Assert.Single(_runs);
    }

    [Fact]
    public async Task Other_sites_are_never_run_twice()
    {
        await Assert.ThrowsAsync<AppException>(() => Run(ExtractionAttempts.ForUrl("https://example.com/1"), _ => throw Failure("ERROR: Unable to extract title")));
        Assert.Single(_runs);
    }

    [Fact]
    public async Task Cancellation_ends_it()
    {
        await Assert.ThrowsAsync<OperationCanceledException>(() => Run(_youTube, _ => throw new OperationCanceledException()));
        Assert.Single(_runs);
        _runs.Clear();
        await Assert.ThrowsAsync<AppException>(() => Run(_youTube, _ =>
        {
            _cancel.Cancel();
            throw Failure("ERROR: Unable to extract title");
        }));
        Assert.Single(_runs);
    }

    [Theory]
    [InlineData(ErrorCode.Timeout, "no result after 30 s")]
    [InlineData(ErrorCode.PlaylistNotSupported, "_type=playlist")]
    [InlineData(ErrorCode.LiveNotSupported, "live_status=is_live")]
    [InlineData(ErrorCode.StoragePermissionDenied, null)]
    public void Errors_found_by_the_app_itself_end_at_once(ErrorCode code, string? detail) =>
        Assert.False(ExtractionAttempts.AnotherClientMayHelp(new AppException(code, detail)));

    [Fact]
    public void Missing_programs_end_it_at_once() => Assert.False(ExtractionAttempts.AnotherClientMayHelp(ToolsUnavailableException.Create()));

    [Theory]
    [InlineData("default-only")]
    [InlineData("no-formats")]
    public async Task Analysis_falls_back_to_the_default_clients(string mode)
    {
        var info = await new MediaInfoService(_runner, _cache).FetchAsync(Url(mode), default);
        Assert.Equal("Phim ngắn", info.Title);
        Assert.Contains("\"18\"", File.ReadAllText(_cache.FindFresh(Url(mode))!), StringComparison.Ordinal);
    }

    [Fact]
    public async Task Failed_analysis_reports_the_last_error()
    {
        var error = await Assert.ThrowsAsync<AppException>(() => new MediaInfoService(_runner, _cache).FetchAsync(Url("refused"), default));
        Assert.Equal(ErrorCode.ExtractorError, error.Code);
        Assert.Contains("default client", error.Detail!, StringComparison.Ordinal);
        Assert.Null(_cache.FindFresh(Url("refused")));
    }

    [Fact]
    public async Task The_limit_of_the_first_attempt_does_not_cut_off_the_second()
    {
        // The default clients take four seconds here, longer than the first limit.
        Attempt[] Limits(double second) =>
            new[] { new Attempt(TimeSpan.FromSeconds(3), _youTube[0].Options.ToArray()), new Attempt(TimeSpan.FromSeconds(second)) };
        var info = await new MediaInfoService(_runner, _cache, _ => Limits(30)).FetchAsync(Url("slow-default"), default);
        Assert.Equal("Phim ngắn", info.Title);
        var error = await Assert.ThrowsAsync<AppException>(
            () => new MediaInfoService(_runner, _cache, _ => Limits(1)).FetchAsync(Url("slow-default"), default));
        Assert.Equal(ErrorCode.Timeout, error.Code);
        Assert.Equal("no result after 1 s", error.Detail);
    }

    [Fact]
    public async Task A_download_uses_the_fast_client()
    {
        await Download("ok");
        Assert.Equal(new[] { "ok fast" }, ToolRuns);
    }

    [Fact]
    public async Task A_download_falls_back_to_the_default_clients()
    {
        await Download("default-only");
        Assert.Equal(new[] { "default-only fast", "default-only" }, ToolRuns);
    }

    [Fact]
    public async Task A_refused_download_runs_at_most_three_times()
    {
        _cache.Put(Url("403"), "stale");
        var error = await Assert.ThrowsAsync<AppException>(() => Download("403"));
        Assert.Equal(YtDlpErrorMapper.Map(Refused), error.Code);
        Assert.Equal(new[] { "saved-stale fast", "403 fast", "403" }, ToolRuns);
    }
}
