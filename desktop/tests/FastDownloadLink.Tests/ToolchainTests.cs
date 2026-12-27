using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;
using Xunit;

namespace FastDownloadLink.Tests;

internal static class Archives
{
    public static byte[] Zip(params (string Name, byte[] Content)[] entries)
    {
        using var stream = new MemoryStream();
        using (var archive = new ZipArchive(stream, ZipArchiveMode.Create, leaveOpen: true))
        {
            foreach (var (name, content) in entries)
            {
                using var target = archive.CreateEntry(name).Open();
                target.Write(content, 0, content.Length);
            }
        }

        return stream.ToArray();
    }

    public static string Sha256(byte[] content)
    {
        using var sha256 = SHA256.Create();
        return string.Concat(sha256.ComputeHash(content).Select(b => b.ToString("x2", CultureInfo.InvariantCulture)));
    }
}

public class ZipExtractorTests
{
    private static readonly byte[] Content = Encoding.UTF8.GetBytes("content");

    [Fact]
    public void Files_and_folders_are_unpacked()
    {
        using var folder = new TestFolder();
        File.WriteAllBytes(folder.Combine("a.zip"), Archives.Zip(("app.exe", Content), ("_internal/", new byte[0]), ("_internal/tệp/x.txt", Content)));
        ZipExtractor.Extract(folder.Combine("a.zip"), folder.Combine("out"), default);
        Assert.Equal("content", File.ReadAllText(folder.Combine("out", "_internal", "tệp", "x.txt")));
        Assert.True(File.Exists(folder.Combine("out", "app.exe")));
    }

    [Theory]
    [InlineData("../evil.txt")]
    [InlineData("..\\evil.txt")]
    [InlineData("a/../../evil.txt")]
    [InlineData("a/..")]
    [InlineData("/evil.txt")]
    [InlineData("\\evil.txt")]
    [InlineData("\\\\server\\share\\evil.txt")]
    [InlineData("C:/evil.txt")]
    [InlineData("C:evil.txt")]
    [InlineData("a.txt:stream")]
    [InlineData("a//b.txt")]
    [InlineData("./a.txt")]
    [InlineData(".. /evil.txt")]
    [InlineData("a./evil.txt")]
    [InlineData("nul")]
    [InlineData("a/NUL")]
    public void Unsafe_names_are_refused_before_anything_is_written(string name)
    {
        using var folder = new TestFolder();
        File.WriteAllBytes(folder.Combine("a.zip"), Archives.Zip(("good.txt", Content), (name, Content)));
        Assert.Throws<InvalidDataException>(() => ZipExtractor.Extract(folder.Combine("a.zip"), folder.Combine("in", "out"), default));
        Assert.Equal(new[] { "a.zip" }, folder.Names());
    }

    [Fact]
    public void Characters_that_windows_does_not_allow_are_refused()
    {
        using var folder = new TestFolder();
        var zip = Archives.Zip(("a_b.txt", Content));
        for (var i = 1; i < zip.Length - 1; i++)
        {
            // In both the local header and the directory.
            if (zip[i - 1] == 'a' && zip[i] == '_' && zip[i + 1] == 'b') zip[i] = (byte)'|';
        }

        File.WriteAllBytes(folder.Combine("a.zip"), zip);
        Assert.Throws<InvalidDataException>(() => ZipExtractor.Extract(folder.Combine("a.zip"), folder.Combine("out"), default));
        Assert.Equal(new[] { "a.zip" }, folder.Names());
    }

    [Fact]
    public void Too_large_or_damaged_archives_are_refused()
    {
        using var folder = new TestFolder();
        File.WriteAllBytes(folder.Combine("a.zip"), Archives.Zip(("zeros", new byte[1_000_000])));
        Assert.Throws<InvalidDataException>(() => ZipExtractor.Extract(folder.Combine("a.zip"), folder.Combine("out"), default, maxBytes: 999_999));
        ZipExtractor.Extract(folder.Combine("a.zip"), folder.Combine("out2"), default, maxBytes: 1_000_000);
        File.WriteAllText(folder.Combine("b.zip"), "not a zip");
        Assert.Throws<InvalidDataException>(() => ZipExtractor.Extract(folder.Combine("b.zip"), folder.Combine("out3"), default));
    }
}

public sealed class HttpFileFetcherTests : IDisposable
{
    private readonly TestFolder _folder = new();
    private readonly LocalServer _server = new();
    private readonly HttpFileFetcher _fetcher = new(allowLoopbackHttp: true, TimeSpan.FromSeconds(30), TimeSpan.FromMilliseconds(1));
    private readonly byte[] _content = new byte[300_000];

    public HttpFileFetcherTests()
    {
        new Random(1).NextBytes(_content);
        _server.Files["file"] = _content;
    }

    private string Target => _folder.Combine("tệp.bin");

    public void Dispose()
    {
        _fetcher.Dispose();
        _server.Dispose();
        _folder.Dispose();
    }

    private Task Download(string path = "file", long maxBytes = 1_000_000, Action<long, long?>? onProgress = null, CancellationToken token = default) =>
        _fetcher.DownloadAsync(_server.Url(path), Target, maxBytes, onProgress, token);

    [Fact]
    public async Task Whole_file_with_progress()
    {
        var last = (0L, (long?)0L);
        await Download(onProgress: (received, total) => last = (received, total));
        Assert.Equal(_content, File.ReadAllBytes(Target));
        Assert.Equal((300_000L, (long?)300_000L), last);
    }

    [Fact]
    public async Task A_partial_file_is_continued()
    {
        File.WriteAllBytes(Target, _content.Take(100_000).ToArray());
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Target));
        Assert.Equal(new[] { "file bytes=100000-" }, _server.Requests);
    }

    [Fact]
    public async Task Lost_connections_are_continued()
    {
        _server.CutAfter.Enqueue(100_000);
        _server.CutAfter.Enqueue(50_000);
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Target));
        Assert.Equal(3, _server.Requests.Count);
        Assert.Contains("bytes=", _server.Requests.Last(), StringComparison.Ordinal);
    }

    [Theory]
    [InlineData(100_000, true)]
    [InlineData(300_000, false)]
    [InlineData(400_000, false)]
    public async Task Starts_over_when_the_server_cannot_continue(int existing, bool ignoreRange)
    {
        _server.IgnoreRange = ignoreRange;
        File.WriteAllBytes(Target, new byte[existing]);
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Target));
    }

    [Fact]
    public async Task Redirects_are_followed_and_keep_the_range()
    {
        _server.Redirects["a"] = "/b";
        _server.Redirects["b"] = _server.Url("file").AbsoluteUri;
        File.WriteAllBytes(Target, _content.Take(10).ToArray());
        await Download("a");
        Assert.Equal(_content, File.ReadAllBytes(Target));
        Assert.Equal(_server.Url("b"), await _fetcher.ReadRedirectAsync(_server.Url("a"), default));
    }

    [Fact]
    public async Task Only_https_is_accepted_also_after_a_redirect()
    {
        _server.Redirects["out"] = "http://example.com/file";
        _server.Redirects["loop"] = "/loop";
        Assert.Contains("HTTPS", (await Assert.ThrowsAsync<AppException>(() => Download("out"))).Detail!, StringComparison.Ordinal);
        Assert.Contains("redirects", (await Assert.ThrowsAsync<AppException>(() => Download("loop"))).Detail!, StringComparison.Ordinal);
        using var strict = new HttpFileFetcher();
        var error = await Assert.ThrowsAsync<AppException>(() => strict.DownloadAsync(_server.Url("file"), Target, 1_000_000, null, default));
        Assert.Contains("HTTPS", error.Detail!, StringComparison.Ordinal);
    }

    [Fact]
    public async Task Missing_and_too_large_files_are_errors()
    {
        Assert.Equal(ErrorCode.Network, (await Assert.ThrowsAsync<AppException>(() => Download("none"))).Code);
        Assert.Single(_server.Requests); // Not worth a second attempt.
        await Assert.ThrowsAsync<AppException>(() => Download(maxBytes: 299_999));
        await Assert.ThrowsAsync<AppException>(() => _fetcher.ReadTextAsync(_server.Url("file"), 1000, default));
    }

    [Fact]
    public async Task A_silent_server_is_a_timeout()
    {
        using var impatient = new HttpFileFetcher(allowLoopbackHttp: true, TimeSpan.FromSeconds(1), TimeSpan.FromMilliseconds(1));
        _server.Stall = true;
        var error = await Assert.ThrowsAsync<AppException>(() => impatient.DownloadAsync(_server.Url("file"), Target, 1_000_000, null, default));
        Assert.Equal(ErrorCode.Timeout, error.Code);
    }

    [Fact]
    public async Task Cancelling_while_waiting_for_data_is_immediate_and_keeps_the_part()
    {
        using var slow = new HttpFileFetcher(allowLoopbackHttp: true, TimeSpan.FromMinutes(1), TimeSpan.Zero);
        _server.Stall = true;
        using var cancel = new CancellationTokenSource();
        long received = 0;
        var download = slow.DownloadAsync(_server.Url("file"), Target, 1_000_000, (bytes, _) => received = bytes, cancel.Token);
        await FakeTools.UntilAsync(() => received == 150_000);
        var elapsed = Stopwatch.StartNew();
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => download);
        Assert.True(elapsed.Elapsed < FakeTools.Within(1));
        Assert.Equal(150_000, new FileInfo(Target).Length);
        _server.Stall = false;
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Target));
    }
}

public sealed partial class ToolchainTests : IDisposable
{
    private readonly TestFolder _folder = new();
    private readonly LocalServer _server = new();
    private readonly HttpFileFetcher _fetcher = new(allowLoopbackHttp: true, TimeSpan.FromSeconds(5), TimeSpan.Zero);
    private readonly byte[] _exe = File.ReadAllBytes(FakeTools.Exe);
    private readonly byte[] _ffmpegArchive = Encoding.ASCII.GetBytes("unpacked by the stand-in");
    private readonly DateTimeOffset _now = new(2026, 1, 1, 0, 0, 0, TimeSpan.Zero);

    public ToolchainTests()
    {
        _server.Files["qjs"] = _server.Files["7zr"] = _exe;
        _server.Files["ffmpeg"] = _ffmpegArchive;
        Release("2026.01.02");
    }

    private string Root => _folder.Combine("tools");

    private string StateText => FakeTools.ReadShared(Path.Combine(Root, "current.json"));

    public void Dispose()
    {
        _fetcher.Dispose();
        _server.Dispose();
        _folder.Dispose();
    }

    private void Release(string tag, bool broken = false, bool wrongHash = false)
    {
        var entries = new List<(string, byte[])> { ("yt-dlp.exe", _exe), ("_internal/lib.txt", new byte[10]) };
        if (broken) entries.Add(("broken.txt", new byte[1]));
        var zip = Archives.Zip(entries.ToArray());
        var hash = wrongHash ? new string('0', 64) : Archives.Sha256(zip);
        _server.Files["ytdlp/download/" + tag + "/yt-dlp_win.zip"] = zip;
        _server.Files["ytdlp/download/" + tag + "/SHA2-256SUMS"] = Encoding.ASCII.GetBytes(
            new string('1', 64) + "  yt-dlp_win.zip.sig\n" + hash + "  yt-dlp_win.zip\n");
        _server.Redirects["ytdlp/latest"] = "/ytdlp/tag/" + tag;
    }

    private ToolManifest Manifest(string qjsVersion = "0.1", string? qjsHash = null)
    {
        PinnedFile File_(string name, string version, byte[] content, string? hash = null) =>
            new(version, _server.Url(name).AbsoluteUri, content.Length, hash ?? Archives.Sha256(content));
        return new ToolManifest(
            _server.Url("ytdlp/"), File_("ffmpeg", "9.1", _ffmpegArchive), File_("qjs", qjsVersion, _exe, qjsHash), File_("7zr", "26.06", _exe));
    }

    private Toolchain Create(ToolManifest? manifest = null) => new(Root, _fetcher, manifest ?? Manifest());

    private string[] Versions(string tool) =>
        new DirectoryInfo(Path.Combine(Root, tool)).GetDirectories().Select(directory => directory.Name).OrderBy(name => name, StringComparer.Ordinal).ToArray();

    private sealed class Reports : IProgress<ToolProgress>
    {
        public List<ToolProgress> All { get; } = new();

        public void Report(ToolProgress value) => All.Add(value);
    }

    [Theory]
    [Cultures]
    public void Everything_is_installed_and_found_again(string culture) => TestCultures.Run(culture, () =>
    {
        var toolchain = Create();
        Assert.Null(toolchain.Current);
        var reports = new Reports();
        toolchain.EnsureReadyAsync(reports, default).GetAwaiter().GetResult();

        var tools = Create().Current!;
        Assert.Equal(Path.Combine(Root, "yt-dlp", "2026.01.02", "yt-dlp.exe"), tools.YtDlpPath);
        Assert.True(File.Exists(Path.Combine(tools.Helpers.FfmpegDirectory, "ffprobe.exe")));
        Assert.Equal(Path.Combine(Root, "qjs", "0.1", "qjs.exe"), tools.Helpers.QuickJsPath);
        Assert.Empty(Directory.GetFileSystemEntries(Path.Combine(Root, "staging")));

        var zipSize = _server.Files["ytdlp/download/2026.01.02/yt-dlp_win.zip"].Length;
        var total = zipSize + 2 * _exe.Length + _ffmpegArchive.Length;
        Assert.All(reports.All, report => Assert.Equal(total, report.TotalBytes));
        Assert.Equal(total, reports.All.Last().DownloadedBytes);
        Assert.Equal(reports.All.Select(report => report.DownloadedBytes).OrderBy(bytes => bytes), reports.All.Select(report => report.DownloadedBytes));

        var requests = _server.Requests.Count;
        Create().EnsureReadyAsync(null, default).GetAwaiter().GetResult();
        Assert.Equal(requests, _server.Requests.Count);
    });

    [Fact]
    public async Task A_wrong_pinned_hash_is_never_installed()
    {
        var toolchain = Create(Manifest(qjsHash: new string('0', 64)));
        var error = await Assert.ThrowsAsync<AppException>(() => toolchain.EnsureReadyAsync(null, default));
        Assert.Contains("SHA-256", error.Detail!, StringComparison.Ordinal);
        Assert.Equal(2, _server.Requests.Count(request => request == "qjs"));
        Assert.Null(toolchain.Current);
        Assert.False(Directory.Exists(Path.Combine(Root, "qjs")));
        Assert.Empty(Directory.GetFiles(Path.Combine(Root, "staging")));

        // What was installed before the failure is kept.
        await Create().EnsureReadyAsync(null, default);
        Assert.Single(_server.Requests, request => request.EndsWith(".zip", StringComparison.Ordinal));
    }

    [Fact]
    public async Task A_wrong_yt_dlp_hash_is_never_installed()
    {
        Release("2026.01.02", wrongHash: true);
        await Assert.ThrowsAsync<AppException>(() => Create().EnsureReadyAsync(null, default));
        Assert.False(Directory.Exists(Path.Combine(Root, "yt-dlp")));
    }

    [Fact]
    public async Task A_damaged_download_is_repeated_once()
    {
        Directory.CreateDirectory(Path.Combine(Root, "staging"));
        File.WriteAllBytes(Path.Combine(Root, "staging", "qjs-0.1.download"), new byte[1000]);
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        Assert.NotNull(toolchain.Current);
        Assert.Equal(new[] { "qjs bytes=1000-", "qjs" }, _server.Requests.Where(request => request.StartsWith("qjs", StringComparison.Ordinal)));
    }

    [Fact]
    public async Task Update_uses_the_new_version_and_keeps_one_old_one()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        var changes = 0;
        toolchain.YtDlpChanged += () => changes++;
        var updater = new YtDlpUpdater(toolchain, () => true, () => _now);
        Assert.Equal(YtDlpUpdateResult.UpToDate, await updater.UpdateIfDueAsync(default));
        Assert.Equal(YtDlpUpdateResult.Skipped, await updater.UpdateIfDueAsync(default));

        Release("2026.02.01");
        Assert.Equal(YtDlpUpdateResult.Skipped, await new YtDlpUpdater(toolchain, () => false, () => _now).UpdateAsync(default));
        Assert.Equal(YtDlpUpdateResult.Updated, await updater.UpdateAsync(default));
        Assert.Equal(new[] { "2026.01.02", "2026.02.01" }, Versions("yt-dlp"));
        Release("2026.02.01.123456");
        Assert.Equal(YtDlpUpdateResult.Updated, await updater.UpdateAsync(default));
        Assert.Equal(new[] { "2026.02.01", "2026.02.01.123456" }, Versions("yt-dlp"));
        Release("2026.01.15");
        Assert.Equal(YtDlpUpdateResult.UpToDate, await updater.UpdateAsync(default));
        Assert.Equal(2, changes);
        Assert.Equal("2026.02.01.123456", Create().YtDlpVersion);
        Assert.Equal(_now, Create().YtDlpCheckedAt);
    }

    [Fact]
    public async Task A_new_version_that_does_not_start_is_not_used()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        Release("2026.02.01", broken: true);
        var updater = new YtDlpUpdater(toolchain, () => true, () => _now);
        await Assert.ThrowsAsync<AppException>(() => updater.UpdateIfDueAsync(default));
        Assert.Equal("2026.01.02", toolchain.YtDlpVersion);
        Assert.NotNull(toolchain.Current);
        Assert.Equal(new[] { "2026.01.02" }, Versions("yt-dlp"));
        Assert.Empty(Directory.GetDirectories(Path.Combine(Root, "staging")));
        // Tried again with the next start: the release may have been replaced.
        await Assert.ThrowsAsync<AppException>(() => updater.UpdateIfDueAsync(default));
    }

    [Fact]
    public async Task A_running_version_is_not_deleted()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        var updater = new YtDlpUpdater(toolchain, () => true, () => _now);
        using (File.Open(toolchain.Current!.YtDlpPath, FileMode.Open, FileAccess.Read, FileShare.Read))
        {
            Release("2026.02.01");
            await updater.UpdateAsync(default);
            Release("2026.03.01");
            await updater.UpdateAsync(default);
            Assert.True(File.Exists(Path.Combine(Root, "yt-dlp", "2026.01.02", "_internal", "lib.txt")));
        }

        Release("2026.04.01");
        await updater.UpdateAsync(default);
        Assert.Equal(new[] { "2026.03.01", "2026.04.01" }, Versions("yt-dlp"));
    }

    [Fact]
    public async Task A_new_pinned_version_replaces_the_old_one()
    {
        await Create().EnsureReadyAsync(null, default);
        var toolchain = Create(Manifest(qjsVersion: "0.2"));
        Assert.NotNull(toolchain.Current); // The old one works until the new one is there.
        await toolchain.EnsureReadyAsync(null, default);
        Assert.Equal(new[] { "0.2" }, Versions("qjs"));
        Assert.Contains("0.2", toolchain.Current!.Helpers.QuickJsPath, StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("{ not json")]
    [InlineData("{\"versions\":{\"yt-dlp\":\"..\\\\..\\\\evil\",\"qjs\":\"\"}}")]
    [InlineData("null")]
    public async Task Damaged_state_means_a_new_installation(string text)
    {
        await Create().EnsureReadyAsync(null, default);
        File.WriteAllText(Path.Combine(Root, "current.json"), text);
        var toolchain = Create();
        Assert.Null(toolchain.Current);
        await toolchain.EnsureReadyAsync(null, default);
        Assert.NotNull(toolchain.Current);
        Assert.Contains("2026.01.02", StateText, StringComparison.Ordinal);
    }

    [Fact]
    public async Task Deleted_program_is_installed_again()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        File.Delete(toolchain.Current!.YtDlpPath);
        Assert.Null(toolchain.Current);
        await toolchain.EnsureReadyAsync(null, default);
        Assert.NotNull(toolchain.Current);
    }

    [Fact]
    public async Task A_staging_folder_that_cannot_be_read_does_not_block_later_installations()
    {
        var toolchain = Create();
        await toolchain.EnsureReadyAsync(null, default);
        var staging = new DirectoryInfo(Path.Combine(Root, "staging"));
        var rule = new FileSystemAccessRule(WindowsIdentity.GetCurrent().User!, FileSystemRights.ListDirectory, AccessControlType.Deny);
        var security = staging.GetAccessControl();
        security.AddAccessRule(rule);
        staging.SetAccessControl(security);
        try
        {
            Assert.Throws<UnauthorizedAccessException>(() => staging.GetDirectories());
            await toolchain.EnsureReadyAsync(null, default); // Everything is there; only cleaning up fails.
        }
        finally
        {
            security.RemoveAccessRule(rule);
            staging.SetAccessControl(security);
        }

        using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        await toolchain.EnsureReadyAsync(null, limit.Token);
    }

    [Fact]
    public async Task Staging_is_cleaned()
    {
        Directory.CreateDirectory(Path.Combine(Root, "staging", "qjs-1"));
        var old = Path.Combine(Root, "staging", "old.download");
        var recent = Path.Combine(Root, "staging", "recent.download");
        File.WriteAllText(old, "x");
        File.SetLastWriteTimeUtc(old, DateTime.UtcNow.AddDays(-8));
        File.WriteAllText(recent, "x");
        await Create().CleanStagingAsync();
        Assert.Equal(new[] { recent }, Directory.GetFileSystemEntries(Path.Combine(Root, "staging")));
    }

    [Theory]
    [InlineData("https://github.com/yt-dlp/yt-dlp/releases/tag/2026.12.12", "2026.12.12")]
    [InlineData("https://github.com/yt-dlp/yt-dlp/releases/tag/2026.12.12.232323", "2026.12.12.232323")]
    [InlineData("https://github.com/yt-dlp/yt-dlp/releases/tag/nightly", null)]
    [InlineData("https://github.com/yt-dlp/yt-dlp/releases/tag/..%5C2026.12.12", null)]
    [InlineData("https://github.com/login", null)]
    public void Tag_of_a_release_page(string page, string? expected) => Assert.Equal(expected, ToolManifest.TagOf(new Uri(page)));

    [Fact]
    public void Checksum_list()
    {
        var hash = new string('A', 64);
        Assert.Equal(new string('a', 64), ToolManifest.FindChecksum("x\r\n" + hash + " *a.zip\r\n", "a.zip"));
        Assert.Null(ToolManifest.FindChecksum(hash + "  aa.zip\n" + hash.Substring(1) + "  a.zip", "a.zip"));
    }

    [Fact]
    public void Update_check_is_due_after_a_week()
    {
        Assert.True(YtDlpUpdater.IsDue(null, _now));
        Assert.False(YtDlpUpdater.IsDue(_now.AddDays(-6.9), _now));
        Assert.True(YtDlpUpdater.IsDue(_now.AddDays(-7), _now));
        Assert.True(YtDlpUpdater.IsDue(_now.AddDays(1), _now));
    }

    [Fact]
    public void Pinned_files_come_from_github_over_https()
    {
        var manifest = ToolManifest.Default;
        foreach (var url in new[] { manifest.Ffmpeg.Url, manifest.QuickJs.Url, manifest.SevenZip.Url, manifest.YtDlpLatest, manifest.YtDlpFile("1", "a") })
        {
            Assert.StartsWith("https://github.com/", url.AbsoluteUri, StringComparison.Ordinal);
        }

        Assert.All(new[] { manifest.Ffmpeg, manifest.QuickJs, manifest.SevenZip }, file => Assert.Matches("^[0-9a-f]{64}$", file.Sha256));
    }
}
