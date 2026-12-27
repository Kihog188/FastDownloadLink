using System;
using System.IO;
using System.Linq;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;
using Xunit;

namespace FastDownloadLink.Tests;

/// <summary>Behaviour that only exists on Windows and is therefore not part of the shared cases.</summary>
public class WindowsRulesTests
{
    private const string Folder = @"D:\Media\FastDL";
    private static readonly FormatChoice Video720 = new FormatChoice.Video(720);

    private static string Media(string title, FormatChoice choice, string ext = "mp4", string folder = Folder) =>
        FileNames.MediaFileName(folder, title, choice, ext, _ => false);

    [Theory]
    [InlineData("Clip", "Clip.mp4")]
    [InlineData("Clip...", "Clip.mp4")]
    [InlineData("Clip. .", "Clip.mp4")]
    [InlineData("CON", "_CON.mp4")]
    [InlineData("nul", "_nul.mp4")]
    [InlineData("Com1", "_Com1.mp4")]
    [InlineData("LPT9.part", "_LPT9.part.mp4")]
    [InlineData("AUX .x", "_AUX .x.mp4")]
    [InlineData("COM0", "COM0.mp4")]
    [InlineData("CONSOLE", "CONSOLE.mp4")]
    public void Original_media_names(string title, string expected)
    {
        foreach (var culture in TestCultures.All)
        {
            TestCultures.Run(culture, () => Assert.Equal(expected, Media(title, FormatChoice.Original)));
        }
    }

    [Fact]
    public void Media_names_with_quality_are_never_device_names() => Assert.Equal("CON [720p].mp4", Media("CON", Video720));

    [Fact]
    public void Taken_media_names_get_a_number()
    {
        var taken = new[] { "Clip [720p].mp4", "Clip [720p] (1).mp4" };
        Assert.Equal("Clip [720p] (2).mp4", FileNames.MediaFileName(Folder, "Clip", Video720, "mp4", taken.Contains));
    }

    [Fact]
    public void Long_media_paths_stay_below_260_characters_and_keep_the_quality()
    {
        var folder = @"D:\" + new string('f', 170);
        var calls = 0;
        var name = FileNames.MediaFileName(folder, new string('x', 300), Video720, "webm", _ => ++calls <= 999);
        Assert.EndsWith("x [720p] (999).webm", name, StringComparison.Ordinal);
        Assert.Equal(259, Path.Combine(folder, name).Length);
        // A pair of surrogates is kept or dropped as a whole.
        name = Media(string.Concat(Enumerable.Repeat("\U0001F3B5", 100)), Video720, "mp4", folder + "f");
        Assert.DoesNotContain("\uD83C [", name, StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("Sample archive.zip", "Sample archive.zip")]
    [InlineData("Project files.part1.rar", "Project files.part1.rar")]
    [InlineData("a:b?.7z.001", "a_b_.7z.001")]
    [InlineData("Sample.zip. ", "Sample.zip")]
    [InlineData("CON.zip", "_CON.zip")]
    [InlineData("con.part1.rar", "_con.part1.rar")]
    [InlineData("  two  spaces.zip", "  two  spaces.zip")]
    [InlineData("...", "archive")]
    public void Archive_names(string original, string expected) => Assert.Equal(expected, FileNames.ArchiveFileName(Folder, original));

    [Theory]
    [InlineData("Tiếng Việt có dấu 01.mp4", "Tiếng Việt có dấu 01.mp4")]
    [InlineData("Tie\u0302\u0301ng Vie\u0323\u0302t.mp4", "Tie\u0302\u0301ng Vie\u0323\u0302t.mp4")]
    [InlineData("日本語 の  名前　テスト.mkv", "日本語 の  名前　テスト.mkv")]
    [InlineData("a\u202E4pm.mp4", "a4pm.mp4")]
    [InlineData("\U0001F468\u200D\U0001F469 b.mp4", "\U0001F468\U0001F469 b.mp4")]
    [InlineData("clip.exe", "clip.exe.webm")]
    [InlineData("clip.e\u200Dxe. ", "clip.exe.webm")]
    [InlineData("Vol 1.2", "Vol 1.2.webm")]
    [InlineData("Show.S01E02", "Show.S01E02.webm")]
    [InlineData("con.mp4", "_con.mp4")]
    [InlineData(".mp4", "video.mp4")]
    [InlineData("\u202E", "video.webm")]
    public void Original_names_stay_as_they_are_and_always_are_media(string original, string expected) =>
        Assert.Equal(expected, FileNames.OriginalFileName(Folder, original, "webm", _ => false));

    [Fact]
    public void Every_part_of_a_set_loses_the_same_invisible_characters()
    {
        const string stem = "Bộ ảnh \U0001F468\u200D\U0001F469\u202E 名";
        var names = new[] { ".part1.rar", ".part2.rar", ".r00", ".7z.001" }.Select(suffix => FileNames.ArchiveFileName(Folder, stem + suffix));
        Assert.Equal(
            new[] { ".part1.rar", ".part2.rar", ".r00", ".7z.001" }.Select(suffix => "Bộ ảnh \U0001F468\U0001F469 名" + suffix), names);
    }

    [Theory]
    [InlineData("a.mp4", true)]
    [InlineData("a.MKV", true)]
    [InlineData("a.wmv", true)]
    [InlineData("a.rmvb", true)]
    [InlineData("a.S01E02", false)]
    [InlineData("a.mp3", true)]
    [InlineData("a.zip", true)]
    [InlineData("a.part2.rar", true)]
    [InlineData("a.r01", true)]
    [InlineData("a.7z.001", true)]
    [InlineData("a.exe", false)]
    [InlineData("a.mp4.exe", false)]
    [InlineData("a.scr", false)]
    [InlineData("a.lnk", false)]
    [InlineData("a.bat", false)]
    [InlineData("a.html", false)]
    [InlineData("a.exe.", false)]
    [InlineData("a.exe:b.mp4", false)]
    [InlineData("a", false)]
    public void Only_media_and_archives_are_opened(string name, bool expected) =>
        Assert.Equal(expected, FileNames.CanOpen(@"D:\Media.mp4\" + name));

    [Fact]
    public void Archive_names_are_not_cut_to_the_media_limits()
    {
        var name = new string('中', 190) + ".zip";
        Assert.Equal(name, FileNames.ArchiveFileName(Folder, name));
    }

    [Fact]
    public void Parts_of_a_long_set_are_cut_at_the_same_place()
    {
        for (var length = 180; length <= 260; length++)
        {
            var stem = new string('x', length);
            var suffixes = new[] { ".part1.rar", ".part10.rar", ".part100.rar", ".r00", ".7z.001" };
            var names = suffixes.Select(suffix => FileNames.ArchiveFileName(Folder, stem + suffix)).ToList();
            var stems = names.Select((name, i) => name.Substring(0, name.Length - suffixes[i].Length)).Distinct();
            Assert.Single(stems);
            Assert.All(names, name => Assert.True(Path.Combine(Folder, "99", name).Length < 260));
        }
    }

    [Theory]
    [InlineData("ERROR: unable to write data: [WinError 112] There is not enough space on the disk", ErrorCode.NoSpace)]
    [InlineData("ERROR: Unable to rename file: [WinError 32] The process cannot access the file", ErrorCode.PostprocessError)]
    [InlineData("ERROR: unable to open for writing: [WinError 5] Access is denied: 'media.mp4'", ErrorCode.StoragePermissionDenied)]
    [InlineData("ERROR: [x] 1: Unable to download webpage: [WinError 10060] ...", ErrorCode.Timeout)]
    [InlineData("ERROR: [x] 1: Unable to download JSON metadata: [WinError 10061] ...", ErrorCode.Network)]
    [InlineData("ERROR: [x] 1: Unable to download JSON metadata: [Errno 11001] getaddrinfo failed", ErrorCode.Network)]
    [InlineData("ERROR: [WinError 1125] something else", ErrorCode.Unknown)]
    public void Windows_error_numbers(string message, ErrorCode expected) => Assert.Equal(expected, YtDlpErrorMapper.Map(message));

    [Fact]
    public void Shortened_log_keeps_the_tail()
    {
        var text = YtDlpErrorMapper.Shorten(new string('x', 5_000) + "ERROR: tail\r\n")!;
        Assert.Equal(YtDlpErrorMapper.MaxDetailLength, text.Length);
        Assert.StartsWith("…x", text, StringComparison.Ordinal);
        Assert.EndsWith("ERROR: tail", text, StringComparison.Ordinal);
        Assert.Equal("short", YtDlpErrorMapper.Shorten(" short\n"));
        Assert.Null(YtDlpErrorMapper.Shorten(null));
    }

    [Fact]
    public void Complete_argument_lists()
    {
        var tools = new YtDlpToolPaths(@"C:\Users\Người dùng\tools\ffmpeg", @"C:\tools\qjs.exe");
        var environment = new[]
        {
            "--ignore-config", "--no-plugin-dirs", "--no-cache-dir", "--encoding", "utf-8",
            "--ffmpeg-location", @"C:\Users\Người dùng\tools\ffmpeg",
            "--no-js-runtimes", "--js-runtimes", @"quickjs:C:\tools\qjs.exe",
        };
        const string url = "https://example.com/a?b=1&c=%20";

        var info = YtDlpArgs.Info(tools, url);
        Assert.Equal(environment.Concat(YtDlpArgs.InfoOptions()).Concat(new[] { "--", url }), info);

        var download = YtDlpArgs.Download(tools, url, Video720, container: VideoContainer.Mkv);
        var expected = environment
            .Concat(YtDlpArgs.DownloadOptions())
            .Concat(new[] { "-o", "media.%(ext)s" })
            .Concat(YtDlpArgs.FormatOptions(Video720, false, VideoContainer.Mkv))
            .Concat(new[] { "--", url });
        Assert.Equal(expected, download);
        Assert.DoesNotContain("--print", download);
    }

    [Fact]
    public void Sniffer_reads_only_the_header_of_a_stream()
    {
        var data = new byte[10_000];
        new byte[] { 0x1A, 0x45, 0xDF, 0xA3 }.CopyTo(data, 0);
        "webm".Select(c => (byte)c).ToArray().CopyTo(data, 5_000);
        using var stream = new MemoryStream(data);
        Assert.Equal("mkv", ContainerSniffer.Sniff(stream));
        Assert.Equal(4096, stream.Position);
        Assert.Null(ContainerSniffer.Sniff(new MemoryStream()));
    }
}

public class QueueRulesTests
{
    private static DownloadItem Item(long id, DownloadStatus status, Platform platform = Platform.YouTube) =>
        new() { Id = id, Status = status, Platform = platform };

    [Fact]
    public void At_most_two_items_run()
    {
        var items = new[] { Item(1, DownloadStatus.Downloading), Item(2, DownloadStatus.Processing), Item(3, DownloadStatus.Queued) };
        Assert.Null(QueueRules.NextToStart(items));
        items[0].Status = DownloadStatus.Completed;
        Assert.Equal(3, QueueRules.NextToStart(items)?.Id);
    }

    [Fact]
    public void Others_may_pass_while_the_source_accepts_only_one_connection()
    {
        var items = new[]
        {
            Item(1, DownloadStatus.Downloading, Platform.Pixeldrain),
            Item(2, DownloadStatus.Queued, Platform.Pixeldrain),
            Item(3, DownloadStatus.Queued),
        };
        Assert.Equal(2, QueueRules.NextToStart(items)?.Id);
        Assert.Equal(3, QueueRules.NextToStart(items, maxPixeldrain: 1)?.Id);
        Assert.Equal(3, QueueRules.NextToStart(items, canStart: item => item.Id != 2)?.Id);
        items[2].Status = DownloadStatus.Canceled;
        Assert.Null(QueueRules.NextToStart(items, maxPixeldrain: 1));
        items[0].Status = DownloadStatus.Failed;
        items[0].ErrorCode = ErrorCode.FileLocked;
        Assert.Equal(2, QueueRules.NextToStart(items)?.Id);
        items[0].ErrorCode = ErrorCode.RateLimited;
        Assert.Null(QueueRules.NextToStart(items));
    }

    [Fact]
    public void Barrier_can_exclude_the_item_itself()
    {
        var item = Item(1, DownloadStatus.Failed, Platform.Pixeldrain);
        item.ErrorCode = ErrorCode.RateLimited;
        Assert.True(QueueRules.HasRateLimitBarrier(new[] { item }));
        Assert.False(QueueRules.HasRateLimitBarrier(new[] { item }, excludingId: 1));
    }

    [Fact]
    public void A_starting_item_can_wait_again_but_a_processing_one_cannot()
    {
        Assert.True(QueueRules.CanChange(DownloadStatus.Downloading, DownloadStatus.Queued));
        Assert.False(QueueRules.CanChange(DownloadStatus.Processing, DownloadStatus.Queued));
    }
}

public class ModelTests
{
    [Fact]
    public void Format_choices_are_compared_by_value()
    {
        Assert.Equal(new FormatChoice.Video(720), new FormatChoice.Video(720));
        Assert.Equal(new FormatChoice.Video(720).GetHashCode(), new FormatChoice.Video(720).GetHashCode());
        Assert.NotEqual<FormatChoice>(new FormatChoice.Video(720), new FormatChoice.Video(1080));
        Assert.NotEqual<FormatChoice>(new FormatChoice.Audio(AudioContainer.M4a), new FormatChoice.Audio(AudioContainer.Mp3));
        Assert.True(new FormatChoice.Video(1) != FormatChoice.Original);
        FormatChoice? none = null;
        Assert.True(none == null && none != FormatChoice.Original);
    }

    [Fact]
    public void Retry_after_freeing_space_is_offered()
    {
        Assert.True(ErrorCode.NoSpace.IsRetryable());
        Assert.True(ErrorCode.FileLocked.IsRetryable());
        Assert.True(ErrorCode.StoragePermissionDenied.IsRetryable());
        Assert.False(ErrorCode.UnsupportedFile.IsRetryable());
        Assert.True(ErrorCode.ExtractorError.SuggestsEngineUpdate());
        Assert.False(ErrorCode.Network.SuggestsEngineUpdate());
    }
}
