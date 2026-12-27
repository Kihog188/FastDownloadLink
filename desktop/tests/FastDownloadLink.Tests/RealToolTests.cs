using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;
using Xunit;
using Xunit.Abstractions;

namespace FastDownloadLink.Tests;

/// <summary>
/// Needs the network and the real programs, so it only runs when FDL_REAL_TOOLS names a folder for them. The tools
/// stay there for the next run; downloaded media is deleted.
/// </summary>
internal sealed class RealToolsFactAttribute : FactAttribute
{
    public static readonly string? Folder = Environment.GetEnvironmentVariable("FDL_REAL_TOOLS");

    public RealToolsFactAttribute()
    {
        if (string.IsNullOrEmpty(Folder)) Skip = "Set FDL_REAL_TOOLS to a folder to run this test.";
    }
}

[Trait("Category", "RealTools")]
public sealed class RealToolTests : IDisposable
{
    // Big Buck Bunny, (c) Blender Foundation, CC BY 3.0. The first has separate streams, the second is one MP4 file.
    private const string SplitUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ";
    private const string SingleUrl = "https://archive.org/details/BigBuckBunny_124";

    private readonly ITestOutputHelper _output;
    private readonly HttpFileFetcher _fetcher = new();
    private readonly string _root = RealToolsFactAttribute.Folder ?? "";

    public RealToolTests(ITestOutputHelper output) => _output = output;

    private string Media => Path.Combine(_root, "media", "Phim ngắn đã tải");

    public void Dispose()
    {
        _fetcher.Dispose();
        if (_root.Length > 0) WorkDirectory.DeleteAsync(Path.Combine(_root, "media")).Wait();
    }

    private Toolchain Tools() => new(Path.Combine(_root, "tools"), _fetcher);

    private async Task<(YtDlpRunner Runner, InfoJsonCache Cache, ToolSet Tools)> ReadyAsync()
    {
        var toolchain = Tools();
        await toolchain.EnsureReadyAsync(null, default);
        return (new YtDlpRunner(() => toolchain.Current), new InfoJsonCache(Path.Combine(_root, "media", "info")), toolchain.Current!);
    }

    private void Log(string text) => _output.WriteLine(text);

    [RealToolsFact]
    public async Task A1_first_setup_installs_verified_tools()
    {
        await WorkDirectory.DeleteAsync(Path.Combine(_root, "tools"), TimeSpan.FromSeconds(10));
        var toolchain = Tools();
        Assert.Null(toolchain.Current);
        var elapsed = Stopwatch.StartNew();
        ToolProgress? last = null;
        await toolchain.EnsureReadyAsync(new Reporter(progress => last = progress), default);
        Log("installed in " + elapsed.Elapsed + ", " + last!.DownloadedBytes + " of " + last.TotalBytes + " bytes");
        Assert.Equal(last.TotalBytes, last.DownloadedBytes);
        foreach (var file in new DirectoryInfo(Path.Combine(_root, "tools")).GetFiles("*.exe", SearchOption.AllDirectories))
        {
            Log(file.FullName + " " + file.Length);
        }

        Log(File.ReadAllText(Path.Combine(_root, "tools", "current.json")));
        Assert.NotNull(toolchain.Current);
        Assert.Equal(YtDlpUpdateResult.UpToDate, await new YtDlpUpdater(toolchain, () => true).UpdateAsync(default));
    }

    [RealToolsFact]
    public async Task A2_wrong_pinned_hash_is_refused()
    {
        var real = ToolManifest.Default;
        var qjs = new PinnedFile(real.QuickJs.Version, real.QuickJs.Url.AbsoluteUri, real.QuickJs.Size, new string('0', 64));
        var root = Path.Combine(_root, "wrong-hash");
        // yt-dlp is taken as installed, so that only the pinned file is downloaded.
        Directory.CreateDirectory(Path.Combine(root, "yt-dlp", "1"));
        File.WriteAllText(Path.Combine(root, "yt-dlp", "1", "yt-dlp.exe"), "");
        File.WriteAllText(Path.Combine(root, "current.json"), "{\"versions\":{\"yt-dlp\":\"1\"}}");
        var manifest = new ToolManifest(new Uri("https://github.com/yt-dlp/yt-dlp/releases/"), real.Ffmpeg, qjs, real.SevenZip);
        var error = await Assert.ThrowsAsync<AppException>(() => new Toolchain(root, _fetcher, manifest).EnsureReadyAsync(null, default));
        Log(error.Detail!);
        Assert.Contains("SHA-256", error.Detail!, StringComparison.Ordinal);
        Assert.False(Directory.Exists(Path.Combine(root, "qjs")));
        Assert.True(await WorkDirectory.DeleteAsync(root));
    }

    [RealToolsFact]
    public async Task B_download_as_mp4_mkv_and_m4a()
    {
        var (runner, cache, tools) = await ReadyAsync();
        var downloader = new YtDlpDownloader(runner, cache);
        var problems = new List<string>();
        foreach (var url in new[] { SplitUrl, SingleUrl })
        {
            try
            {
                var elapsed = Stopwatch.StartNew();
                var info = await new MediaInfoService(runner, cache).FetchAsync(url, default);
                Log(info.ExtractorKey + ": " + info.Title + ", " + info.Formats.Count + " formats, analysed in " + elapsed.Elapsed);
                // The second source has its 300p version only as OGG, which is kept as it is.
                var video = new FormatChoice.Video(url == SplitUrl ? 144 : 360);
                await CheckAsync(url, video, VideoContainer.Mp4, "mp4", "mov,mp4", hasVideo: true);
                await CheckAsync(url, video, VideoContainer.Mkv, "mkv", "matroska", hasVideo: true);
                await CheckAsync(url, new FormatChoice.Audio(AudioContainer.M4a), VideoContainer.Mp4, "m4a", "mov,mp4", hasVideo: false);
            }
            catch (AppException e)
            {
                problems.Add(url + ": " + e.Code + " " + e.Detail);
            }
        }

        Assert.True(problems.Count == 0, string.Join("\n", problems));

        async Task CheckAsync(string url, FormatChoice choice, VideoContainer container, string extension, string format, bool hasVideo)
        {
            var work = Path.Combine(Media, extension);
            var elapsed = Stopwatch.StartNew();
            var saved = cache.FindFresh(url) != null;
            var path = await downloader.DownloadAsync(new YtDlpDownloadRequest(url, choice, work) { Container = container }, null, null, default);
            var probe = await ToolProcess.RunAsync(
                Path.Combine(tools.Helpers.FfmpegDirectory, "ffprobe.exe"),
                new[] { "-v", "error", "-show_entries", "format=format_name,duration:stream=codec_type,codec_name,height", "-of", "compact", path },
                work);
            Log(Path.GetFileName(path) + " " + new FileInfo(path).Length + " bytes in " + elapsed.Elapsed + ", saved info " + saved + "\n" + probe.Output);
            Assert.Equal("media." + extension, Path.GetFileName(path));
            Assert.Equal(0, probe.ExitCode);
            Assert.Contains("format_name=" + format, probe.Output, StringComparison.Ordinal);
            Assert.Contains("codec_type=audio", probe.Output, StringComparison.Ordinal);
            Assert.Equal(hasVideo, probe.Output.IndexOf("codec_type=video", StringComparison.Ordinal) >= 0);
            Assert.True(await WorkDirectory.DeleteAsync(work));
        }
    }

    [RealToolsFact]
    public async Task C1_cancel_while_downloading()
    {
        var (runner, cache, _) = await ReadyAsync();
        var work = Path.Combine(Media, "hủy khi tải");
        using var cancel = new CancellationTokenSource();
        var bytes = 0L;
        var download = new YtDlpDownloader(runner, cache).DownloadAsync(
            new YtDlpDownloadRequest(SplitUrl, new FormatChoice.Video(1080), work), progress => bytes = progress.DownloadedBytes ?? 0, null, cancel.Token);
        await WaitAsync(() => bytes > 1_000_000 || download.IsCompleted);
        await CancelAsync(download, cancel, work, "yt-dlp.exe");
    }

    [RealToolsFact]
    public async Task C2_cancel_while_merging()
    {
        var (runner, cache, _) = await ReadyAsync();
        var work = Path.Combine(Media, "hủy khi ghép");
        using var cancel = new CancellationTokenSource();
        // The largest size, so that merging takes long enough to be interrupted.
        var download = new YtDlpDownloader(runner, cache).DownloadAsync(
            new YtDlpDownloadRequest(SplitUrl, new FormatChoice.Video(1080), work), null, null, cancel.Token);
        await WaitAsync(() => File.Exists(Path.Combine(work, "media.temp.mp4")) || download.IsCompleted, minutes: 10);
        await CancelAsync(download, cancel, work, "ffmpeg.exe");
    }

    [RealToolsFact]
    public async Task C3_cancel_while_converting()
    {
        var (_, cache, tools) = await ReadyAsync();
        var work = Path.Combine(Media, "hủy khi chuyển đổi");
        Directory.CreateDirectory(work);
        // A long source on disk makes the ffmpeg step take several seconds.
        var ffmpeg = Path.Combine(tools.Helpers.FfmpegDirectory, "ffmpeg.exe");
        var source = Path.Combine(work, "media.webm");
        var made = await ToolProcess.RunAsync(
            ffmpeg, new[] { "-v", "error", "-f", "lavfi", "-i", "sine=duration=14400", "-c:a", "libopus", "-b:a", "64k", source }, work);
        Assert.True(made.ExitCode == 0, made.ErrorOutput);
        using var server = new LocalServer();
        server.Files["clip.webm"] = File.ReadAllBytes(source);
        File.Delete(source);

        using var cancel = new CancellationTokenSource();
        var download = new YtDlpDownloader(new YtDlpRunner(() => tools), cache).DownloadAsync(
            new YtDlpDownloadRequest(server.Url("clip.webm").AbsoluteUri, new FormatChoice.Audio(AudioContainer.Mp3), work), null, null, cancel.Token);
        await WaitAsync(() => File.Exists(Path.Combine(work, "media.mp3")) || download.IsCompleted);
        Log("files while converting: " + string.Join(", ", Directory.GetFiles(work).Select(Path.GetFileName)));
        await CancelAsync(download, cancel, work, "ffmpeg.exe");
    }

    [RealToolsFact]
    public async Task E_interrupted_remux_is_not_taken_for_the_finished_file()
    {
        var (_, cache, tools) = await ReadyAsync();
        var work = Path.Combine(Media, "chuyển sang mkv");
        Directory.CreateDirectory(work);
        var ffmpeg = Path.Combine(tools.Helpers.FfmpegDirectory, "ffmpeg.exe");
        // Noise is large, so that copying it into another container takes a moment.
        await RunAsync(
            ffmpeg, work, "-v", "error", "-f", "lavfi", "-i", "nullsrc=s=1280x720:r=25,geq=random(1)*255:128:128", "-f", "lavfi", "-i", "sine", "-t", "4",
            "-c:v", "libx264", "-preset", "ultrafast", "-qp", "10", "-pix_fmt", "yuv420p", "-c:a", "aac", "short.mp4");
        await RunAsync(ffmpeg, work, "-v", "error", "-stream_loop", "3", "-i", "short.mp4", "-c", "copy", "long.mp4");
        using var server = new LocalServer();
        server.Files["clip.mp4"] = File.ReadAllBytes(Path.Combine(work, "long.mp4"));
        var expected = await PacketsAsync(tools, Path.Combine(work, "long.mp4"));
        File.Delete(Path.Combine(work, "short.mp4"));
        File.Delete(Path.Combine(work, "long.mp4"));

        var size = (long)server.Files["clip.mp4"].Length;
        var downloader = new YtDlpDownloader(new YtDlpRunner(() => tools), cache);
        var request = new YtDlpDownloadRequest(server.Url("clip.mp4").AbsoluteUri, new FormatChoice.Video(1080), work) { Container = VideoContainer.Mkv };
        var partial = new FileInfo(Path.Combine(work, "media.mkv"));
        using var cancel = new CancellationTokenSource();
        var download = downloader.DownloadAsync(request, null, null, cancel.Token);
        await WaitAsync(() =>
        {
            partial.Refresh();
            return (partial.Exists && partial.Length > 1_000_000) || download.IsCompleted;
        });
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => download);
        partial.Refresh();
        Log("source " + size + " bytes, left behind: " + string.Join(", ", new DirectoryInfo(work).GetFiles().Select(file => file.Name + " " + file.Length)));
        Assert.True(partial.Exists && partial.Length < size * 9 / 10, "Not interrupted in the middle");
        Assert.True(File.Exists(Path.Combine(work, "media.mp4")));

        var path = await downloader.DownloadAsync(request, null, null, default);
        var actual = await PacketsAsync(tools, path);
        Log(Path.GetFileName(path) + " " + new FileInfo(path).Length + " bytes, packets " + actual + ", source packets " + expected);
        Assert.Equal("media.mkv", Path.GetFileName(path));
        Assert.Equal(expected, actual);
        Assert.False(File.Exists(Path.Combine(work, "media.mp4")));
        Assert.Empty(ToolProcesses());
    }

    [RealToolsFact]
    public async Task F_sound_is_extracted_from_a_file_on_disk()
    {
        var (_, _, tools) = await ReadyAsync();
        var work = Path.Combine(Media, "tách âm thanh");
        Directory.CreateDirectory(work);
        var directory = tools.Helpers.FfmpegDirectory;
        var ffmpeg = Path.Combine(directory, "ffmpeg.exe");
        foreach (var (codec, extension) in new[] { ("aac", "mp4"), ("libopus", "mkv") })
        {
            var source = Path.Combine(work, "media.part");
            await RunAsync(
                ffmpeg, work, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc", "-f", "lavfi", "-i", "sine", "-t", "3",
                "-c:v", "libx264", "-c:a", codec, "-f", extension == "mkv" ? "matroska" : "mp4", source);
            foreach (var container in new[] { AudioContainer.M4a, AudioContainer.Mp3 })
            {
                var path = await AudioExtractor.ExtractAsync(directory, source, container, default);
                var probe = await RunAsync(
                    Path.Combine(directory, "ffprobe.exe"), work, "-v", "error", "-show_entries", "format=duration:stream=codec_name", "-of", "compact", path);
                Log(codec + " to " + Path.GetFileName(path) + ": " + probe.Replace("\r\n", " "));
                Assert.Contains(container == AudioContainer.M4a ? "codec_name=aac" : "codec_name=mp3", probe, StringComparison.Ordinal);
                Assert.Single(probe.Split('\n'), line => line.StartsWith("stream", StringComparison.Ordinal));
            }
        }

        var silent = Path.Combine(work, "silent.mp4");
        await RunAsync(ffmpeg, work, "-v", "error", "-f", "lavfi", "-i", "testsrc", "-t", "1", silent);
        var error = await Assert.ThrowsAsync<AppException>(() => AudioExtractor.ExtractAsync(directory, silent, AudioContainer.M4a, default));
        Assert.Equal(ErrorCode.PostprocessError, error.Code);

        var many = Path.Combine(work, "long.wav");
        await RunAsync(ffmpeg, work, "-v", "error", "-f", "lavfi", "-i", "sine", "-t", "7200", many);
        using var cancel = new CancellationTokenSource();
        var extraction = AudioExtractor.ExtractAsync(directory, many, AudioContainer.Mp3, cancel.Token);
        await WaitAsync(() => File.Exists(Path.Combine(work, "media.temp.mp3")) || extraction.IsCompleted);
        await CancelAsync(extraction, cancel, work, "ffmpeg.exe");
    }

    [RealToolsFact]
    public async Task H_parts_of_an_archive_can_be_unpacked_after_an_interruption()
    {
        await ReadyAsync();
        var source = Path.Combine(Media, "nguồn");
        var target = Path.Combine(Media, "Tải về");
        Directory.CreateDirectory(source);
        var sevenZip = Directory.GetFiles(Path.Combine(_root, "tools", "7zr"), "7zr.exe", SearchOption.AllDirectories).Single();
        var content = new byte[5_000_000];
        new Random(4).NextBytes(content);
        File.WriteAllBytes(Path.Combine(source, "tệp gốc.bin"), content);
        await RunAsync(sevenZip, source, "a", "-v2m", "Bộ mẫu (A).7z", "tệp gốc.bin");
        var parts = Directory.GetFiles(source, "*.7z.*");
        Assert.Equal(3, parts.Length);

        using var server = new LocalServer { ETag = "\"v1\"" };
        using var downloader = new Core.Pixeldrain.PixeldrainDownloader(server.Root, TimeSpan.FromSeconds(5), new[] { TimeSpan.Zero });
        var saver = new FileSaver();
        for (var i = 0; i < parts.Length; i++)
        {
            var bytes = File.ReadAllBytes(parts[i]);
            server.Files["api/file/Part000" + i] = bytes;
            server.CutAfter.Enqueue(bytes.Length / 2);
            var work = Path.Combine(Media, "work" + i);
            var file = await downloader.DownloadAsync("Part000" + i, bytes.Length, work, null, default);
            var name = Path.GetFileName(parts[i]);
            var item = new DownloadItem { Title = name, FileName = name, ArchiveType = "7Z", DownloadFolder = target };
            Assert.Equal(Path.Combine(target, name), saver.Save(item, file));
        }

        Log(string.Join(", ", server.Requests));
        await RunAsync(sevenZip, target, "x", "Bộ mẫu (A).7z.001", "-oout");
        Assert.Equal(content, File.ReadAllBytes(Path.Combine(target, "out", "tệp gốc.bin")));
    }

    /// <summary>Everything connected as in the app, without a window.</summary>
    [RealToolsFact]
    public void G_whole_app()
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            var dispatcher = System.Windows.Threading.Dispatcher.CurrentDispatcher;
            SynchronizationContext.SetSynchronizationContext(new System.Windows.Threading.DispatcherSynchronizationContext(dispatcher));
            // Not the class of the app, which would open its window.
            var app = new System.Windows.Application { ShutdownMode = System.Windows.ShutdownMode.OnExplicitShutdown };
            foreach (var name in new[] { "Themes/Theme.Light", "Strings/Strings.en" })
            {
                app.Resources.MergedDictionaries.Add(new System.Windows.ResourceDictionary
                {
                    Source = new Uri("/FastDownloadLink;component/" + name + ".xaml", UriKind.Relative),
                });
            }

            var run = UseAppAsync();
            run.ContinueWith(_ => dispatcher.InvokeShutdown(), TaskScheduler.Default);
            System.Windows.Threading.Dispatcher.Run();
            failure = run.Exception?.InnerException;
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        Assert.True(thread.Join(TimeSpan.FromMinutes(8)), "Timed out");
        var log = Path.Combine(_root, "data", "error.log");
        if (File.Exists(log)) Log(File.ReadAllText(log));
        WorkDirectory.DeleteAsync(Path.Combine(_root, "data")).Wait();
        Assert.True(failure == null, failure?.ToString());
        Assert.Empty(ToolProcesses());
    }

    private async Task UseAppAsync()
    {
        async Task Until(Func<bool> condition, string what)
        {
            var elapsed = Stopwatch.StartNew();
            while (!condition())
            {
                Assert.True(elapsed.Elapsed < TimeSpan.FromMinutes(3), "Timed out: " + what);
                await Task.Delay(20);
            }
        }

        var dialogs = new FakeDialogs { OnClose = _ => true };
        using var services = new App.AppServices(dialogs, new AppPaths(_root));
        services.Settings.Update(settings => settings.DownloadFolder = Media);
        var main = services.Main;
        main.Settings.Language = AppLanguage.Vietnamese;
        await services.StartAsync();
        var home = main.Home;
        home.Input = SingleUrl; // Needs no JavaScript, so the time limit does not depend on the speed of the computer.
        home.SubmitCommand.Execute();
        await Until(() => home.Result is App.ViewModels.SingleResult or App.ViewModels.ErrorResult, "analysis");
        if (home.Result is App.ViewModels.ErrorResult error) throw new InvalidOperationException(error.Message);
        var single = (App.ViewModels.SingleResult)home.Result;
        Log(single.Title + " | " + single.Meta + " | " + single.ThumbnailUrl + " | " + string.Join(", ", single.VideoOptions.Select(option => option.AccessibleName)));
        single.SelectedOption = single.VideoOptions.Last();
        home.DownloadCommand.Execute();
        await Until(() => main.Downloads.Active!.Count == 1 && main.Notice != null, "queue");
        Log(main.Notice!.Text + " | " + main.Notice.ActionText);
        var row = main.Downloads.Active![0];
        var seen = new List<string>();
        row.PropertyChanged += (_, _) =>
        {
            var text = row.State + " " + row.StatusText;
            if (seen.LastOrDefault() != text) seen.Add(text);
        };
        await Until(() => main.Downloads.Done!.Count == 1 || row.State == App.Controls.DownloadRowState.Failed, "download");
        Log(string.Join(" / ", seen));
        Assert.True(main.Downloads.Done!.Count == 1, row.StatusText);
        var done = main.Downloads.Done[0];
        Log(done.AccessibleName + " | " + done.Item.FilePath);
        // The working directory is deleted right after the item has completed.
        await Until(() => Directory.GetFileSystemEntries(Media).Length == 1, "cleaning");
        Assert.Equal(new[] { done.Item.FilePath! }, Directory.GetFileSystemEntries(Media));

        // Closing in the middle of a download leaves no process and keeps the item.
        home.Input = SingleUrl;
        home.SubmitCommand.Execute();
        await Until(() => home.Result is App.ViewModels.SingleResult, "second analysis");
        ((App.ViewModels.SingleResult)home.Result).SelectedOption = ((App.ViewModels.SingleResult)home.Result).VideoOptions[0];
        home.DownloadCommand.Execute();
        await Until(() => main.Downloads.Active!.Count == 1 && main.Downloads.Active[0].Progress > 0, "second download");
        var elapsed = Stopwatch.StartNew();
        Assert.True(await main.TryCloseAsync());
        Log("closed after " + elapsed.ElapsedMilliseconds + " ms");
        Assert.True(elapsed.Elapsed < TimeSpan.FromSeconds(3));
        Assert.Empty(ToolProcesses());
        Assert.Contains("Interrupted", File.ReadAllText(Path.Combine(_root, "data", "downloads.json")), StringComparison.Ordinal);
    }

    private static async Task<string> RunAsync(string program, string directory, params string[] arguments)
    {
        var result = await ToolProcess.RunAsync(program, arguments, directory);
        Assert.True(result.ExitCode == 0, result.ErrorOutput);
        return result.Output;
    }

    private static async Task<string> PacketsAsync(ToolSet tools, string path) => (await RunAsync(
        Path.Combine(tools.Helpers.FfmpegDirectory, "ffprobe.exe"), Path.GetDirectoryName(path)!,
        "-v", "error", "-count_packets", "-show_entries", "stream=codec_name,nb_read_packets", "-of", "compact", path)).Trim();

    private static async Task WaitAsync(Func<bool> condition, int minutes = 3)
    {
        var elapsed = Stopwatch.StartNew();
        while (!condition() && elapsed.Elapsed < TimeSpan.FromMinutes(minutes)) await Task.Delay(10);
        Assert.True(condition(), "Timed out");
    }

    private async Task CancelAsync(Task<string> download, CancellationTokenSource cancel, string work, string expectedProcess)
    {
        Assert.False(download.IsCompleted, download.Exception?.ToString());
        var running = ToolProcesses();
        Log("before: " + string.Join(", ", running));
        Assert.Contains(running, name => name.StartsWith(expectedProcess, StringComparison.OrdinalIgnoreCase));
        var elapsed = Stopwatch.StartNew();
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => download);
        var stopped = elapsed.Elapsed;
        Assert.True(await WorkDirectory.DeleteAsync(work));
        Log("processes ended after " + stopped.TotalMilliseconds.ToString("F0", CultureInfo.InvariantCulture) + " ms, files deleted after "
            + elapsed.Elapsed.TotalMilliseconds.ToString("F0", CultureInfo.InvariantCulture) + " ms");
        Assert.Empty(ToolProcesses());
        Assert.False(Directory.Exists(work));
        Assert.True(elapsed.Elapsed < TimeSpan.FromSeconds(3));
    }

    /// <summary>Running programs from the tools folder of this test, whoever started them.</summary>
    private List<string> ToolProcesses()
    {
        var result = new List<string>();
        foreach (var process in Process.GetProcesses())
        {
            using (process)
            {
                if (process.ProcessName is not ("yt-dlp" or "ffmpeg" or "ffprobe" or "qjs")) continue;
                try
                {
                    var path = process.MainModule!.FileName;
                    if (path.StartsWith(Path.GetFullPath(_root), StringComparison.OrdinalIgnoreCase)) result.Add(Path.GetFileName(path) + " " + process.Id);
                }
                catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception)
                {
                    // Ended while it was looked at.
                }
            }
        }

        return result;
    }

    private sealed class Reporter : IProgress<ToolProgress>
    {
        private readonly Action<ToolProgress> _action;

        public Reporter(Action<ToolProgress> action) => _action = action;

        public void Report(ToolProgress value) => _action(value);
    }
}
