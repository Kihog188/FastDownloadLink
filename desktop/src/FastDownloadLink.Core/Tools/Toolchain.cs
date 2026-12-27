using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Tools;

/// <summary>Progress of installing the helper programs.</summary>
public sealed class ToolProgress
{
    internal ToolProgress(long downloadedBytes, long? totalBytes)
    {
        DownloadedBytes = downloadedBytes;
        TotalBytes = totalBytes;
    }

    public long DownloadedBytes { get; }

    /// <summary>Size of everything that has to be downloaded, null until it is known.</summary>
    public long? TotalBytes { get; }
}

/// <summary>
/// Installs yt-dlp, ffmpeg and QuickJS into a private folder and knows which version is in use. A file from the
/// network is only started after its SHA-256 was checked, and a version is only used after it has started once.
/// <para>
/// Layout: <c>{tool}\{version}\</c>, <c>current.json</c> with the versions in use, and <c>staging\</c> for
/// everything unfinished. A new version gets a new folder, so running downloads are not disturbed.
/// </para>
/// </summary>
public sealed class Toolchain
{
    private const string YtDlp = "yt-dlp";
    private const string Ffmpeg = "ffmpeg";
    private const string QuickJs = "qjs";
    private const string SevenZip = "7zr";
    private const int MaxChecksumBytes = 64 * 1024;
    private const long MaxYtDlpBytes = 200L * 1024 * 1024;

    /// <summary>Download plus unpacked files, with some room.</summary>
    private const long YtDlpDiskBytes = 100L * 1024 * 1024;
    private const long FfmpegDiskBytes = 300L * 1024 * 1024;

    /// <summary>The first start of a new program can be slow while an antivirus checks it.</summary>
    private static readonly TimeSpan TestRunTimeout = TimeSpan.FromSeconds(60);

    private readonly SemaphoreSlim _installing = new(1, 1);
    private readonly string _root;
    private readonly ToolManifest _manifest;
    private readonly HttpFileFetcher _fetcher;
    private readonly Func<string, long?> _freeBytes;
    private volatile State _state;

    public Toolchain(string directory, HttpFileFetcher fetcher)
        : this(directory, fetcher, ToolManifest.Default, DiskSpace.FreeBytes)
    {
    }

    /// <param name="freeBytes">Free space for a folder, null when unknown.</param>
    internal Toolchain(string directory, HttpFileFetcher fetcher, ToolManifest manifest, Func<string, long?>? freeBytes = null)
    {
        _freeBytes = freeBytes ?? (_ => null);
        _root = directory;
        _manifest = manifest;
        _fetcher = fetcher;
        _state = ReadState();
    }

    /// <summary>Raised on a background thread after another yt-dlp version came into use.</summary>
    public event Action? YtDlpChanged;

    /// <summary>Raised on a background thread after any program was installed.</summary>
    public event Action? Changed;

    /// <summary>The installed programs, or null when one is missing.</summary>
    public ToolSet? Current => HasFfmpeg ? Engine : null;

    /// <summary>
    /// What is needed to read links and to download single files: like <see cref="Current"/>, but ffmpeg may still be
    /// missing. yt-dlp then finds nothing in the ffmpeg folder and works without it.
    /// </summary>
    public ToolSet? Engine
    {
        get
        {
            var state = _state;
            if (!IsInstalled(YtDlp, state) || !IsInstalled(QuickJs, state)) return null;
            return new ToolSet(
                Path.Combine(DirectoryOf(YtDlp, state), "yt-dlp.exe"),
                new YtDlpToolPaths(DirectoryOf(Ffmpeg, state), Path.Combine(DirectoryOf(QuickJs, state), "qjs.exe")));
        }
    }

    public bool HasFfmpeg => FfmpegDirectory != null;

    /// <summary>Folder with ffmpeg.exe and ffprobe.exe, or null when they are missing.</summary>
    public string? FfmpegDirectory
    {
        get
        {
            var state = _state;
            return IsInstalled(Ffmpeg, state) ? DirectoryOf(Ffmpeg, state) : null;
        }
    }

    public string? YtDlpVersion => _state.Versions.TryGetValue(YtDlp, out var version) ? version : null;

    /// <summary>Last completed check for a new yt-dlp version.</summary>
    internal DateTimeOffset? YtDlpCheckedAt => _state.YtDlpCheckedAt;

    private string Staging => Path.Combine(_root, "staging");

    /// <summary>
    /// Deletes what an earlier run of the app left unfinished, except recent downloads, which are continued. Call
    /// once, before anything is installed.
    /// </summary>
    public async Task CleanStagingAsync()
    {
        try
        {
            var staging = new DirectoryInfo(Staging);
            if (!staging.Exists) return;
            foreach (var directory in staging.GetDirectories()) await WorkDirectory.DeleteAsync(directory.FullName).ConfigureAwait(false);
            foreach (var file in staging.GetFiles())
            {
                if (DateTime.UtcNow - file.LastWriteTimeUtc > TimeSpan.FromDays(7)) file.Delete();
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Tried again with the next start.
        }
    }

    /// <summary>
    /// Starts every installed program once and forgets those that are gone or do not start, for example after an
    /// antivirus removed a part. <see cref="EnsureReadyAsync"/> then installs them again.
    /// </summary>
    /// <returns>True when a program has to be installed again.</returns>
    public async Task<bool> FindBrokenAsync(CancellationToken cancellationToken)
    {
        var broken = false;
        foreach (var (tool, argument) in new[] { (YtDlp, "--version"), (QuickJs, "--version"), (Ffmpeg, "-version") })
        {
            await _installing.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                if (IsInstalled(tool, _state) && await StartsAsync(tool, argument, cancellationToken).ConfigureAwait(false)) continue;
                broken = true;
                if (_state.Versions.ContainsKey(tool)) SaveState(state => state.Versions.Remove(tool));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // The state file cannot be written now: found again with the next failure.
            }
            finally
            {
                _installing.Release();
            }
        }

        return broken;
    }

    /// <summary>Installs what is missing or older than this version of the app expects.</summary>
    /// <exception cref="AppException">Failed. Calling again continues with what was already received.</exception>
    public async Task EnsureReadyAsync(IProgress<ToolProgress>? progress, CancellationToken cancellationToken)
    {
        await RunExclusiveAsync(
            async () =>
            {
                var needsYtDlp = !IsInstalled(YtDlp, _state);
                var needsFfmpeg = !IsInstalled(Ffmpeg, _state, _manifest.Ffmpeg.Version);
                var needsSevenZip = needsFfmpeg && !IsInstalled(SevenZip, _state, _manifest.SevenZip.Version);
                var needsQuickJs = !IsInstalled(QuickJs, _state, _manifest.QuickJs.Version);

                var pinned = (needsFfmpeg ? _manifest.Ffmpeg.Size : 0)
                    + (needsSevenZip ? _manifest.SevenZip.Size : 0)
                    + (needsQuickJs ? _manifest.QuickJs.Size : 0);
                var report = new ProgressSum(progress, pinned, hasUnknownPart: needsYtDlp);
                var needed = (needsYtDlp ? YtDlpDiskBytes : 0) + (needsFfmpeg ? FfmpegDiskBytes : 0);
                if (_freeBytes(_root) < needed) throw new AppException(ErrorCode.NoSpace, "Not enough space for the tools");

                // First, because only its size is not known in advance.
                if (needsYtDlp)
                {
                    var tag = await ReadLatestTagAsync(cancellationToken).ConfigureAwait(false);
                    await InstallYtDlpAsync(tag, report, cancellationToken).ConfigureAwait(false);
                    SaveState(state => state.YtDlpCheckedAt = DateTimeOffset.UtcNow);
                }

                if (needsQuickJs) await InstallProgramAsync(QuickJs, _manifest.QuickJs, "--version", report, cancellationToken).ConfigureAwait(false);
                if (needsSevenZip) await InstallProgramAsync(SevenZip, _manifest.SevenZip, "i", report, cancellationToken).ConfigureAwait(false);
                if (needsFfmpeg) await InstallFfmpegAsync(report, cancellationToken).ConfigureAwait(false);
            },
            cancellationToken).ConfigureAwait(false);
    }

    /// <summary>Installs the newest yt-dlp when it is newer than the one in use.</summary>
    /// <returns>True when another version came into use.</returns>
    /// <param name="onNewVersion">Called when there is a newer version, before it is downloaded.</param>
    internal async Task<bool> UpdateYtDlpAsync(DateTimeOffset now, Action? onNewVersion, CancellationToken cancellationToken)
    {
        var updated = false;
        await RunExclusiveAsync(
            async () =>
            {
                var tag = await ReadLatestTagAsync(cancellationToken).ConfigureAwait(false);
                if (!IsInstalled(YtDlp, _state) || IsNewer(tag, YtDlpVersion))
                {
                    onNewVersion?.Invoke();
                    await InstallYtDlpAsync(tag, new ProgressSum(null, 0, true), cancellationToken).ConfigureAwait(false);
                    updated = true;
                }

                SaveState(state => state.YtDlpCheckedAt = now);
            },
            cancellationToken).ConfigureAwait(false);
        return updated;
    }

    internal static bool IsNewer(string tag, string? installed)
    {
        if (!ToolManifest.IsYtDlpVersion(installed)) return true;
        return Version.Parse(tag).CompareTo(Version.Parse(installed!)) > 0;
    }

    private async Task RunExclusiveAsync(Func<Task> work, CancellationToken cancellationToken)
    {
        await _installing.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            Directory.CreateDirectory(Staging);
            await Task.Run(work, cancellationToken).ConfigureAwait(false);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            throw FileErrors.ToAppException(e);
        }
        finally
        {
            try
            {
                await DeleteUnpackedAsync().ConfigureAwait(false);
            }
            finally
            {
                _installing.Release();
            }
        }
    }

    /// <summary>Only complete or partial downloads are worth keeping for the next attempt.</summary>
    private async Task DeleteUnpackedAsync()
    {
        try
        {
            if (!Directory.Exists(Staging)) return;
            foreach (var directory in Directory.GetDirectories(Staging)) await WorkDirectory.DeleteAsync(directory).ConfigureAwait(false);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Tried again with the next start. The result of the installation is not affected.
        }
    }

    private async Task<string> ReadLatestTagAsync(CancellationToken cancellationToken)
    {
        var page = await _fetcher.ReadRedirectAsync(_manifest.YtDlpLatest, cancellationToken).ConfigureAwait(false);
        return ToolManifest.TagOf(page) ?? throw new AppException(ErrorCode.Unknown, "Unexpected address of the newest yt-dlp release");
    }

    private async Task InstallYtDlpAsync(string tag, ProgressSum report, CancellationToken cancellationToken)
    {
        // The checksum comes from the same release: this finds damaged files, not a compromised release.
        var checksums = await _fetcher
            .ReadTextAsync(_manifest.YtDlpFile(tag, ToolManifest.YtDlpChecksums), MaxChecksumBytes, cancellationToken)
            .ConfigureAwait(false);
        var sha256 = ToolManifest.FindChecksum(checksums, ToolManifest.YtDlpArchive)
            ?? throw new AppException(ErrorCode.Unknown, "yt-dlp " + tag + ": no checksum for " + ToolManifest.YtDlpArchive);
        var archive = await DownloadAsync(
            YtDlp, tag, _manifest.YtDlpFile(tag, ToolManifest.YtDlpArchive), sha256, null, report, cancellationToken).ConfigureAwait(false);

        var unpacked = NewStagingDirectory(YtDlp);
        try
        {
            ZipExtractor.Extract(archive, unpacked, cancellationToken);
        }
        catch (InvalidDataException e)
        {
            throw new AppException(ErrorCode.Unknown, "yt-dlp " + tag + ": " + e.Message, e);
        }

        await UseAsync(YtDlp, tag, unpacked, archive, "--version", cancellationToken).ConfigureAwait(false);
        YtDlpChanged?.Invoke();
    }

    /// <summary>A tool that is a single exe file.</summary>
    private async Task InstallProgramAsync(
        string tool, PinnedFile file, string testArgument, ProgressSum report, CancellationToken cancellationToken)
    {
        var download = await DownloadAsync(tool, file.Version, file.Url, file.Sha256, file.Size, report, cancellationToken).ConfigureAwait(false);
        var directory = NewStagingDirectory(tool);
        File.Copy(download, Path.Combine(directory, tool + ".exe"));
        await UseAsync(tool, file.Version, directory, download, testArgument, cancellationToken).ConfigureAwait(false);
    }

    private async Task InstallFfmpegAsync(ProgressSum report, CancellationToken cancellationToken)
    {
        var file = _manifest.Ffmpeg;
        var archive = await DownloadAsync(Ffmpeg, file.Version, file.Url, file.Sha256, file.Size, report, cancellationToken).ConfigureAwait(false);
        var directory = NewStagingDirectory(Ffmpeg);
        var programs = new[] { "ffmpeg.exe", "ffprobe.exe" };

        // "e" ignores the folders stored in the archive, so nothing can be written outside of the target.
        var arguments = new List<string> { "e", archive, "-o" + directory, "-y", "-bd", "-r" };
        arguments.AddRange(programs);
        var sevenZip = Path.Combine(DirectoryOf(SevenZip, _state), SevenZip + ".exe");
        var result = await ToolProcess.RunAsync(sevenZip, arguments, directory, cancellationToken: cancellationToken).ConfigureAwait(false);
        if (result.ExitCode != 0 || programs.Any(name => !File.Exists(Path.Combine(directory, name))))
        {
            throw new AppException(YtDlpErrorMapper.Map(result.ErrorOutput), "Unpacking ffmpeg failed: " + YtDlpErrorMapper.Shorten(result.ErrorOutput));
        }

        await UseAsync(Ffmpeg, file.Version, directory, archive, "-version", cancellationToken).ConfigureAwait(false);
    }

    /// <summary>Downloads into the staging folder. A wrong hash is given one new download.</summary>
    private async Task<string> DownloadAsync(
        string tool, string version, Uri url, string sha256, long? size, ProgressSum report, CancellationToken cancellationToken)
    {
        var path = Path.Combine(Staging, tool + "-" + version + ".download");
        for (var attempt = 1; ; attempt++)
        {
            // Complete already when an earlier installation stopped after the download.
            if (!File.Exists(path) || HashOf(path, cancellationToken) != sha256)
            {
                await _fetcher.DownloadAsync(url, path, size ?? MaxYtDlpBytes, report.Report, cancellationToken).ConfigureAwait(false);
                if (HashOf(path, cancellationToken) != sha256)
                {
                    File.Delete(path);
                    if (attempt == 2) throw new AppException(ErrorCode.Unknown, tool + " " + version + ": wrong SHA-256");
                    continue;
                }
            }

            report.Finish(size ?? new FileInfo(path).Length);
            return path;
        }
    }

    private static string HashOf(string path, CancellationToken cancellationToken)
    {
        using var sha256 = SHA256.Create();
        using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        var buffer = new byte[81920];
        int read;
        while ((read = file.Read(buffer, 0, buffer.Length)) > 0)
        {
            cancellationToken.ThrowIfCancellationRequested();
            sha256.TransformBlock(buffer, 0, read, null, 0);
        }

        sha256.TransformFinalBlock(buffer, 0, 0);
        return BitConverter.ToString(sha256.Hash).Replace("-", "").ToLowerInvariant();
    }

    private async Task<bool> StartsAsync(string tool, string argument, CancellationToken cancellationToken)
    {
        try
        {
            foreach (var program in Directory.GetFiles(DirectoryOf(tool, _state), "*.exe"))
            {
                await TestRunAsync(program, argument, cancellationToken).ConfigureAwait(false);
            }

            return true;
        }
        catch (Exception e) when (e is AppException or IOException or UnauthorizedAccessException)
        {
            return false;
        }
    }

    private static async Task TestRunAsync(string program, string argument, CancellationToken cancellationToken)
    {
        var name = Path.GetFileName(program);
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TestRunTimeout);
        string problem;
        try
        {
            var result = await ToolProcess
                .RunAsync(program, new[] { argument }, Path.GetDirectoryName(program)!, cancellationToken: timeout.Token)
                .ConfigureAwait(false);
            if (result.ExitCode == 0) return;
            problem = "exit code " + result.ExitCode + " " + YtDlpErrorMapper.Shorten(result.ErrorOutput);
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            problem = "no answer";
        }
        catch (AppException e)
        {
            problem = e.Message;
        }

        throw new AppException(ErrorCode.Unknown, name + " does not work: " + problem);
    }

    /// <summary>
    /// Moves a verified folder into place, starts its programs once, and only then records it as the version in use.
    /// Moving comes first because Windows services and antivirus programs hold a new program for several seconds
    /// after its first start, and its folder cannot be moved during that time.
    /// </summary>
    private async Task UseAsync(
        string tool, string version, string directory, string download, string testArgument, CancellationToken cancellationToken)
    {
        var target = Path.Combine(_root, tool, version);
        Directory.CreateDirectory(Path.GetDirectoryName(target)!);
        if (Directory.Exists(target)) await MoveAsync(target, NewStagingPath(tool)).ConfigureAwait(false);
        await MoveAsync(directory, target).ConfigureAwait(false);
        try
        {
            foreach (var program in Directory.GetFiles(target, "*.exe"))
            {
                await TestRunAsync(program, testArgument, cancellationToken).ConfigureAwait(false);
            }
        }
        catch
        {
            await WorkDirectory.DeleteAsync(target).ConfigureAwait(false);
            throw;
        }

        var previous = _state.Versions.TryGetValue(tool, out var old) && old != version ? old : null;
        SaveState(state => state.Versions[tool] = version);
        File.Delete(download);
        // One older yt-dlp stays, because a running download may still use it.
        DeleteOtherVersions(tool, version, tool == YtDlp ? previous : null);
        Changed?.Invoke();
    }

    private void DeleteOtherVersions(string tool, string version, string? alsoKeep)
    {
        foreach (var directory in new DirectoryInfo(Path.Combine(_root, tool)).GetDirectories())
        {
            if (directory.Name == version || directory.Name == alsoKeep) continue;
            try
            {
                // Moving fails as a whole while a program in the folder is running, deleting would remove a part.
                var trash = NewStagingPath(tool);
                directory.MoveTo(trash);
                Directory.Delete(trash, recursive: true);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Tried again with the next version, or with the next cleaning of the staging folder.
            }
        }
    }

    /// <summary>An antivirus can hold a file of a new folder for a moment.</summary>
    private static async Task MoveAsync(string source, string target)
    {
        for (var attempt = 1; ; attempt++)
        {
            try
            {
                Directory.Move(source, target);
                return;
            }
            catch (Exception e) when (attempt < 50 && e is IOException or UnauthorizedAccessException)
            {
                await Task.Delay(200).ConfigureAwait(false);
            }
        }
    }

    private string NewStagingPath(string tool) => Path.Combine(Staging, tool + "-" + Guid.NewGuid().ToString("N").Substring(0, 8));

    private string NewStagingDirectory(string tool) => Directory.CreateDirectory(NewStagingPath(tool)).FullName;

    private string DirectoryOf(string tool, State state) =>
        Path.Combine(_root, tool, state.Versions.TryGetValue(tool, out var version) ? version : "none");

    private bool IsInstalled(string tool, State state, string? requiredVersion = null)
    {
        if (!state.Versions.TryGetValue(tool, out var version)) return false;
        if (requiredVersion != null && version != requiredVersion) return false;
        var directory = DirectoryOf(tool, state);
        return File.Exists(Path.Combine(directory, tool + ".exe"))
            && (tool != Ffmpeg || File.Exists(Path.Combine(directory, "ffprobe.exe")));
    }

    private string StateFile => Path.Combine(_root, "current.json");

    /// <summary>A missing or damaged file means that nothing is installed: the programs are then downloaded again.</summary>
    private State ReadState()
    {
        try
        {
            var state = JsonConvert.DeserializeObject<State>(File.ReadAllText(StateFile), JsonFormat.Settings) ?? new State();
            // The versions become part of paths of programs that are started.
            foreach (var tool in state.Versions.Where(entry => !IsPlainVersion(entry.Value)).Select(entry => entry.Key).ToList())
            {
                state.Versions.Remove(tool);
            }

            return state;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or JsonException)
        {
            return new State();
        }
    }

    private static bool IsPlainVersion(string? version) =>
        !string.IsNullOrEmpty(version) && version![0] != '.' && version.All(c => c is >= '0' and <= '9' or '.') && version.IndexOf("..", StringComparison.Ordinal) < 0;

    private void SaveState(Action<State> change)
    {
        var old = _state;
        var state = new State { YtDlpCheckedAt = old.YtDlpCheckedAt };
        foreach (var entry in old.Versions) state.Versions[entry.Key] = entry.Value;
        change(state);
        AtomicFile.WriteAllText(StateFile, JsonConvert.SerializeObject(state, Formatting.Indented, JsonFormat.Settings));
        _state = state;
    }

    private sealed class State
    {
        [JsonProperty("versions")]
        public Dictionary<string, string> Versions { get; } = new(StringComparer.Ordinal);

        [JsonProperty("ytDlpCheckedAt")]
        public DateTimeOffset? YtDlpCheckedAt { get; set; }
    }

    /// <summary>Adds up the downloads of one installation.</summary>
    private sealed class ProgressSum
    {
        private readonly IProgress<ToolProgress>? _progress;
        private readonly long _pinned;
        private long? _unknownPart;
        private bool _inUnknownPart;
        private long _finished;

        /// <param name="hasUnknownPart">The first download has a size that only the server knows.</param>
        public ProgressSum(IProgress<ToolProgress>? progress, long pinned, bool hasUnknownPart)
        {
            _progress = progress;
            _pinned = pinned;
            _inUnknownPart = hasUnknownPart;
            _unknownPart = hasUnknownPart ? null : 0;
        }

        public void Report(long received, long? total)
        {
            if (_inUnknownPart) _unknownPart = total;
            _progress?.Report(new ToolProgress(_finished + received, _pinned + _unknownPart));
        }

        public void Finish(long size)
        {
            if (_inUnknownPart) _unknownPart = size;
            _inUnknownPart = false;
            _finished += size;
            _progress?.Report(new ToolProgress(_finished, _pinned + _unknownPart));
        }
    }
}
