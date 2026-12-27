using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using Xunit;

namespace FastDownloadLink.Tests;

public class OutputFileTests
{
    private static readonly FormatChoice Video = new FormatChoice.Video(720);

    private static void Write(string path, string content, int ageSeconds = 0)
    {
        File.WriteAllText(path, content, Encoding.ASCII);
        File.SetLastWriteTimeUtc(path, new DateTime(2026, 1, 1, 0, 0, 0, DateTimeKind.Utc).AddSeconds(-ageSeconds));
    }

    [Fact]
    public void Newest_finished_file_is_found()
    {
        using var folder = new TestFolder();
        Assert.Null(OutputFile.FindFinished(folder.Path));
        foreach (var name in new[]
        {
            "media.mp4.part", "media.f137.mp4", "media.f140.m4a.part-Frag3", "media.mp4.ytdl", "media.temp.mp4", "media.part", "media.TMP", "other.mp4",
        })
        {
            Write(folder.Combine(name), "x");
        }

        Write(folder.Combine("media.mov"), "");
        Assert.Null(OutputFile.FindFinished(folder.Path));
        Write(folder.Combine("media.webm"), "x", ageSeconds: 60);
        Write(folder.Combine("media.mp4"), "x", ageSeconds: 30);
        Assert.Equal(folder.Combine("media.mp4"), OutputFile.FindFinished(folder.Path));
    }

    [Theory]
    [InlineData("media.unknown_video", "    ftypisom....", "media.mp4", false)]
    [InlineData("media.unknown_video", "random bytes here", "media.unknown_video", false)]
    [InlineData("media", "<html>captcha</html>", "media.html", true)]
    [InlineData("media", "random bytes here", "media", true)]
    [InlineData("media.mkv", "    ftypisom....", "media.mkv", false)]
    [InlineData("media.php", "    ftypisom....", "media.php", true)]
    public void Unknown_extension_is_replaced(string name, string content, string expected, bool nonMedia)
    {
        using var folder = new TestFolder();
        Write(folder.Combine(name), content);
        var path = OutputFile.WithKnownExtension(folder.Combine(name));
        Assert.Equal(expected, Path.GetFileName(path));
        Assert.Equal(new[] { expected }, folder.Names());
        Assert.Equal(nonMedia, OutputFile.IsNonMedia(path));
    }

    [Theory]
    [InlineData("mkv", "media.mp4|media.mkv", "media.mkv")]
    [InlineData("mkv", "media.webm|MEDIA.MKV", "MEDIA.MKV")]
    [InlineData("m4a", "media.webm|media.m4a", "media.m4a")]
    [InlineData("mp3", "media.m4a|media.mp3", "media.mp3")]
    [InlineData("mkv", "media.mkv", null)]
    [InlineData("mkv", "media.mp4", null)]
    // Merged straight to MKV: the single streams are not sources of a conversion.
    [InlineData("mkv", "media.f137.mp4|media.f140.m4a|media.mkv", null)]
    [InlineData("mkv", "media.mp4.part|media.mkv", null)]
    [InlineData("mkv", "media.temp.mkv|media.mkv|other.mp4", null)]
    public void Interrupted_conversion(string extension, string names, string? expected) =>
        Assert.Equal(expected, OutputFile.LeftoverConversion(names.Split('|'), extension));

    [Fact]
    public void Only_choices_that_convert_in_place_have_leftovers()
    {
        Assert.Equal("mkv", OutputFile.ConvertedExtension(Video, VideoContainer.Mkv));
        Assert.Null(OutputFile.ConvertedExtension(Video, VideoContainer.Mp4));
        Assert.Equal("m4a", OutputFile.ConvertedExtension(new FormatChoice.Audio(AudioContainer.M4a), VideoContainer.Mkv));
        Assert.Equal("mp3", OutputFile.ConvertedExtension(new FormatChoice.Audio(AudioContainer.Mp3), VideoContainer.Mp4));
        Assert.Null(OutputFile.ConvertedExtension(FormatChoice.Original, VideoContainer.Mkv));
    }

    [Theory]
    [InlineData("GET https://user:pw@a.example/v?sig=1&t=2 failed", "GET https://a.example/v failed")]
    [InlineData("'https://a.example/v?u=x@y' and HTTP://b.example/#t", "'https://a.example/v' and HTTP://b.example/")]
    [InlineData("https://user@a.example/v/1", "https://a.example/v/1")]
    [InlineData("https://a.example/@name/1 ok? yes", "https://a.example/@name/1 ok? yes")]
    public void Secrets_in_urls_do_not_reach_the_log(string text, string expected) => Assert.Equal(expected, LogText.WithoutUrlSecrets(text));
}

public sealed class YtDlpDownloaderTests : IDisposable
{
    private static readonly FormatChoice Video = new FormatChoice.Video(720);

    private readonly TestFolder _folder = new();
    private readonly InfoJsonCache _cache;
    private readonly YtDlpDownloader _downloader;
    private readonly MediaInfoService _info;
    private readonly List<DownloadProgress> _progress = new();
    private int _processing;

    public YtDlpDownloaderTests()
    {
        var runner = new YtDlpRunner(() => new ToolSet(FakeTools.Exe, new YtDlpToolPaths(@"C:\no\ffmpeg", @"C:\no\qjs.exe")));
        _cache = new InfoJsonCache(_folder.Combine("info"));
        _downloader = new YtDlpDownloader(runner, _cache);
        _info = new MediaInfoService(runner, _cache);
    }

    private string Work => _folder.Combine("mục 1");

    private string[] Runs => File.ReadAllLines(Path.Combine(Work, "runs.log"));

    public void Dispose() => _folder.Dispose();

    private static string Url(string mode) => "https://example.com/" + mode;

    private YtDlpDownloadRequest Request(string mode) => new(Url(mode), Video, Work);

    private Task<string> Download(YtDlpDownloadRequest request, CancellationToken token = default) =>
        _downloader.DownloadAsync(request, _progress.Add, () => _processing++, token);

    [Fact]
    public async Task Download_reports_progress_and_returns_the_file()
    {
        var path = await Download(Request("ok"));
        Assert.Equal(Path.Combine(Work, "media.mp4"), path);
        Assert.InRange(_progress.Count, 2, 20);
        Assert.Equal(0, _progress[0].Fraction);
        Assert.Equal(1, _progress.Last().Fraction);
        Assert.Equal(10L * 1024 * 1024, _progress.Last().TotalBytes);
        Assert.Equal(1, _processing);
    }

    [Fact]
    public async Task Analysis_saves_the_info_and_the_download_uses_it()
    {
        var info = await _info.FetchAsync(Url("ok"), default);
        Assert.Equal("Phim ngắn", info.Title);
        Assert.StartsWith("{\"id\"", File.ReadAllText(_cache.FindFresh(Url("ok"))!), StringComparison.Ordinal);
        _cache.Put(Url("ok"), "good");
        await Download(Request("ok"));
        Assert.Equal(new[] { "saved-good" }, Runs);
    }

    [Theory]
    [InlineData("playlist", ErrorCode.PlaylistNotSupported)]
    [InlineData("private", ErrorCode.PrivateOrRemoved)]
    public async Task Failed_analysis_saves_nothing(string mode, ErrorCode expected)
    {
        var error = await Assert.ThrowsAsync<AppException>(() => _info.FetchAsync(Url(mode), default));
        Assert.Equal(expected, error.Code);
        Assert.DoesNotContain("secret", error.Detail ?? "", StringComparison.Ordinal);
        Assert.Null(_cache.FindFresh(Url(mode)));
    }

    [Fact]
    public async Task Stale_saved_info_is_dropped_and_the_url_is_used()
    {
        _cache.Put(Url("ok"), "stale");
        await Download(Request("ok"));
        Assert.Equal(new[] { "saved-stale", "ok" }, Runs);
        Assert.Null(_cache.FindFresh(Url("ok")));
    }

    [Fact]
    public async Task A_full_disk_is_not_tried_twice()
    {
        _cache.Put(Url("ok"), "full");
        var error = await Assert.ThrowsAsync<AppException>(() => Download(Request("ok")));
        Assert.Equal(ErrorCode.NoSpace, error.Code);
        Assert.Equal(new[] { "saved-full" }, Runs);
        Assert.NotNull(_cache.FindFresh(Url("ok")));
    }

    [Fact]
    public async Task Plain_files_never_use_saved_info()
    {
        _cache.Put(Url("ok"), "good");
        var request = Request("ok");
        request.DirectFile = true;
        await Download(request);
        request.DirectFile = false;
        request.RateLimitSignals = true;
        await Download(request);
        Assert.Equal(new[] { "ok", "ok" }, Runs);
    }

    [Theory]
    [InlineData("403", false, ErrorCode.Unknown)]
    [InlineData("403", true, ErrorCode.RateLimited)]
    [InlineData("page", true, ErrorCode.RateLimited)]
    [InlineData("page", false, ErrorCode.ExtractorError)]
    [InlineData("page-as-video", false, ErrorCode.ExtractorError)]
    [InlineData("nothing", false, ErrorCode.Unknown)]
    public async Task Failed_downloads(string mode, bool rateLimitSignals, ErrorCode expected)
    {
        var request = Request(mode);
        request.RateLimitSignals = rateLimitSignals;
        Assert.Equal(expected, (await Assert.ThrowsAsync<AppException>(() => Download(request))).Code);
        if (expected == ErrorCode.ExtractorError) Assert.Empty(Directory.GetFiles(Work, "media.*"));
    }

    [Fact]
    public async Task An_interrupted_conversion_is_made_again()
    {
        Directory.CreateDirectory(Work);
        File.WriteAllText(Path.Combine(Work, "media.mp4"), "source");
        File.WriteAllText(Path.Combine(Work, "media.mkv"), "half");
        var request = Request("mkv");
        request.Container = VideoContainer.Mkv;
        // Windows can hold the file for a moment after its writer was stopped.
        var held = File.Open(Path.Combine(Work, "media.mkv"), FileMode.Open, FileAccess.Read, FileShare.Read);
        _ = Task.Delay(300).ContinueWith(_ => held.Dispose(), TaskScheduler.Default);
        var path = await Download(request);
        Assert.Equal("media.mkv", Path.GetFileName(path));
        Assert.Equal("complete", File.ReadAllText(path));
    }

    [Fact]
    public async Task Cancelling_while_merging_leaves_nothing_behind()
    {
        using var cancel = new CancellationTokenSource();
        var download = Download(Request("merging"), cancel.Token);
        await FakeTools.UntilAsync(() => _processing > 0 && File.Exists(Path.Combine(Work, "1.pid")));
        var ids = Directory.GetFiles(Work, "*.pid").Select(path => int.Parse(File.ReadAllText(path), CultureInfo.InvariantCulture)).ToList();
        Assert.Equal(2, ids.Count);
        Assert.Equal(1, _processing);

        var elapsed = Stopwatch.StartNew();
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => download);
        Assert.All(ids, id => Assert.False(FakeTools.IsRunning(id)));
        Assert.True(await WorkDirectory.DeleteAsync(Work));
        Assert.True(elapsed.Elapsed < TimeSpan.FromSeconds(3));
        Assert.False(Directory.Exists(Work));
    }

    [Fact]
    public async Task Missing_tools_are_an_error()
    {
        var info = new MediaInfoService(new YtDlpRunner(() => null), _cache);
        await Assert.ThrowsAsync<AppException>(() => info.FetchAsync(Url("ok"), default));
    }

    [Fact]
    public void Saved_info_replaces_the_url_and_keeps_every_other_option()
    {
        var tools = new YtDlpToolPaths("f", "q");
        var choices = new[] { Video, new FormatChoice.Audio(AudioContainer.M4a), new FormatChoice.Audio(AudioContainer.Mp3), FormatChoice.Original };
        foreach (var choice in choices)
        {
            var fromUrl = YtDlpArgs.Download(tools, Url("a"), choice);
            var saved = YtDlpArgs.Download(tools, Url("a"), choice, infoJsonPath: @"C:\c\a.json");
            Assert.Equal(new[] { "--", Url("a") }, fromUrl.Skip(fromUrl.Count - 2));
            Assert.Equal(fromUrl.Take(fromUrl.Count - 2).Concat(new[] { "--load-info-json", @"C:\c\a.json" }), saved);
        }
    }
}
