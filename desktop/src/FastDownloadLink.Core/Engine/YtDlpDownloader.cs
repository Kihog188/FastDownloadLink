using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Core.Engine;

public sealed class YtDlpDownloadRequest
{
    public YtDlpDownloadRequest(string url, FormatChoice choice, string workingDirectory)
    {
        Url = url;
        Choice = choice;
        WorkingDirectory = workingDirectory;
    }

    public string Url { get; }

    public FormatChoice Choice { get; }

    /// <summary>Folder used by this item only. Partial files in it are continued.</summary>
    public string WorkingDirectory { get; }

    public VideoContainer Container { get; set; } = VideoContainer.Mp4;

    /// <summary>The URL is known to be one plain file.</summary>
    public bool DirectFile { get; set; }

    /// <summary>See <see cref="YtDlpErrorMapper.Map"/>.</summary>
    public bool RateLimitSignals { get; set; }

    /// <summary>A plain file needs no extraction, so there is nothing to save there.</summary>
    internal bool CanUseSavedInfo => !DirectFile && !RateLimitSignals;
}

/// <summary>Downloads one item with yt-dlp.</summary>
public sealed class YtDlpDownloader
{
    private static readonly TimeSpan ProgressInterval = TimeSpan.FromMilliseconds(500);

    private readonly YtDlpRunner _runner;
    private readonly InfoJsonCache _infoCache;

    public YtDlpDownloader(YtDlpRunner runner, InfoJsonCache infoCache)
    {
        _runner = runner;
        _infoCache = infoCache;
    }

    /// <summary>
    /// Cancelling stops all processes before the task ends. Partial files stay in the working directory, so the
    /// caller decides whether to delete them or to continue later.
    /// </summary>
    /// <param name="onProgress">Called on a background thread, at most twice a second plus every 100 %.</param>
    /// <param name="onProcessing">Called once on a background thread when merging or converting starts.</param>
    /// <returns>Full path of the finished file in the working directory.</returns>
    /// <exception cref="AppException"/>
    public Task<string> DownloadAsync(
        YtDlpDownloadRequest request,
        Action<DownloadProgress>? onProgress,
        Action? onProcessing,
        CancellationToken cancellationToken)
    {
        var onLine = LineHandler(onProgress, onProcessing);
        var attempts = ExtractionAttempts.ForUrl(request.Url);
        return CachedInfoFallback.RunAsync(
            request.CanUseSavedInfo ? _infoCache.FindFresh(request.Url) : null,
            _ => _infoCache.Remove(request.Url),
            infoJsonPath => infoJsonPath != null
                // The options matter here too: yt-dlp may extract again by itself when the saved info does not work.
                ? RunAsync(request, infoJsonPath, attempts[0].Options, onLine, cancellationToken)
                : ExtractionAttempts.RunAsync(
                    attempts, attempt => RunAsync(request, null, attempt.Options, onLine, cancellationToken), cancellationToken),
            cancellationToken);
    }

    private async Task<string> RunAsync(
        YtDlpDownloadRequest request,
        string? infoJsonPath,
        IReadOnlyList<string> options,
        Action<string> onLine,
        CancellationToken cancellationToken)
    {
        try
        {
            Directory.CreateDirectory(request.WorkingDirectory);
            await OutputFile
                .DeleteLeftoverConversionAsync(request.WorkingDirectory, request.Choice, request.Container, cancellationToken)
                .ConfigureAwait(false);
            await _runner.DownloadAsync(
                tools => YtDlpArgs.Download(tools, request.Url, request.Choice, request.DirectFile, request.Container, infoJsonPath, options),
                request.WorkingDirectory,
                onLine,
                request.RateLimitSignals,
                cancellationToken).ConfigureAwait(false);

            var file = OutputFile.FindFinished(request.WorkingDirectory)
                ?? throw new AppException(ErrorCode.Unknown, "yt-dlp finished without an output file");
            file = OutputFile.WithKnownExtension(file);
            if (request.RateLimitSignals && OutputFile.IsNonMedia(file))
            {
                throw new AppException(ErrorCode.RateLimited, "A page was sent instead of the file: " + Path.GetFileName(file));
            }

            if (OutputFile.IsPage(file))
            {
                File.Delete(file); // yt-dlp would take it for a finished download the next time.
                throw new AppException(ErrorCode.ExtractorError, "A page was sent instead of the file: " + Path.GetFileName(file));
            }

            return file;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            throw FileErrors.ToAppException(e);
        }
    }

    private static Action<string> LineHandler(Action<DownloadProgress>? onProgress, Action? onProcessing)
    {
        var sinceLast = new Stopwatch();
        var processing = false;
        return line =>
        {
            var parsed = ProgressLineParser.Parse(line);
            switch (parsed.Kind)
            {
                case ProgressLineKind.Progress when !sinceLast.IsRunning || sinceLast.Elapsed >= ProgressInterval || parsed.Percent >= 100f:
                    sinceLast.Restart();
                    onProgress?.Invoke(new DownloadProgress(
                        parsed.Percent / 100.0, parsed.BytesPerSecond, parsed.EtaSeconds, parsed.DownloadedBytes, parsed.TotalBytes));
                    break;
                case ProgressLineKind.Processing when !processing:
                    processing = true;
                    onProcessing?.Invoke();
                    break;
            }
        };
    }
}
