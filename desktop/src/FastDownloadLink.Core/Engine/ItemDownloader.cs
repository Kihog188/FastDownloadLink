using System;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.Core.Engine;

/// <summary>Gets the file of one queue item, whatever the source is.</summary>
public interface IItemDownloader
{
    /// <summary>False while programs that the item needs are not installed.</summary>
    bool CanStart(DownloadItem item);

    /// <returns>Full path of the finished file in <paramref name="workingDirectory"/>.</returns>
    /// <exception cref="AppException"/>
    Task<string> DownloadAsync(
        DownloadItem item, string workingDirectory, Action<DownloadProgress> onProgress, Action onProcessing, CancellationToken cancellationToken);

    /// <summary>Deletes data kept to start the item faster.</summary>
    void Forget(DownloadItem item);
}

public sealed class ItemDownloader : IItemDownloader
{
    private readonly YtDlpDownloader _ytDlp;
    private readonly PixeldrainDownloader _pixeldrain;
    private readonly InfoJsonCache _infoCache;
    private readonly Toolchain _toolchain;
    private readonly ToolSetup _tools;

    public ItemDownloader(
        YtDlpDownloader ytDlp, PixeldrainDownloader pixeldrain, InfoJsonCache infoCache, Toolchain toolchain, ToolSetup tools)
    {
        _ytDlp = ytDlp;
        _pixeldrain = pixeldrain;
        _infoCache = infoCache;
        _toolchain = toolchain;
        _tools = tools;
    }

    public bool CanStart(DownloadItem item) => _tools.Has(NeedsOf(item));

    public async Task<string> DownloadAsync(
        DownloadItem item, string workingDirectory, Action<DownloadProgress> onProgress, Action onProcessing, CancellationToken cancellationToken)
    {
        try
        {
            if (item.Platform == Platform.Pixeldrain)
            {
                return await FromPixeldrainAsync(item, workingDirectory, onProgress, onProcessing, cancellationToken).ConfigureAwait(false);
            }

            var request = new YtDlpDownloadRequest(item.EngineUrl, item.Choice, workingDirectory)
            {
                Container = item.VideoContainer,
                DirectFile = item.DirectFile,
            };
            return await _ytDlp.DownloadAsync(request, onProgress, onProcessing, cancellationToken).ConfigureAwait(false);
        }
        catch (AppException e) when (NeedsOf(item) != ToolNeeds.None && !cancellationToken.IsCancellationRequested && MayBeDamagedTool(e))
        {
            if (!await _tools.RepairIfBrokenAsync(cancellationToken).ConfigureAwait(false)) throw;
            throw ToolsUnavailableException.Create();
        }
    }

    public void Forget(DownloadItem item) => _infoCache.Remove(item.EngineUrl);

    /// <summary>
    /// Every item that yt-dlp might merge or repair waits for ffmpeg, because yt-dlp would otherwise leave a file that
    /// does not play.
    /// </summary>
    internal static ToolNeeds NeedsOf(DownloadItem item)
    {
        var original = item.Choice == FormatChoice.Original;
        if (item.Platform == Platform.Pixeldrain) return original ? ToolNeeds.None : ToolNeeds.Ffmpeg;
        return original && item.DirectFile ? ToolNeeds.Engine : ToolNeeds.Engine | ToolNeeds.Ffmpeg;
    }

    /// <summary>Errors that a missing or damaged program can cause as well.</summary>
    internal static bool MayBeDamagedTool(AppException e) =>
        !ToolsUnavailableException.IsCauseOf(e) && e.Code is ErrorCode.Unknown or ErrorCode.PostprocessError or ErrorCode.ExtractorError;

    /// <summary>The source file as it is, or its sound extracted on this machine.</summary>
    private async Task<string> FromPixeldrainAsync(
        DownloadItem item, string workingDirectory, Action<DownloadProgress> onProgress, Action onProcessing, CancellationToken cancellationToken)
    {
        var id = item.MediaId ?? throw new AppException(ErrorCode.Unknown, "The item has no file id");
        var file = await _pixeldrain
            .DownloadAsync(id, item.SourceSizeBytes, workingDirectory, onProgress, cancellationToken)
            .ConfigureAwait(false);
        if (item.Choice is not FormatChoice.Audio audio) return file;
        // Before the status changes: the item can then still go back to the queue and wait for ffmpeg.
        var ffmpeg = _toolchain.FfmpegDirectory ?? throw ToolsUnavailableException.Create();
        onProcessing();
        return await AudioExtractor.ExtractAsync(ffmpeg, file, audio.Container, cancellationToken).ConfigureAwait(false);
    }
}
