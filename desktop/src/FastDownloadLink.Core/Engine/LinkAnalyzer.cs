using System;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.Core.Engine;

public interface ILinkAnalyzer
{
    /// <summary>
    /// Reads what a link points to. A link for yt-dlp first waits for the programs; time limits start after that.
    /// </summary>
    /// <exception cref="AppException">
    /// Failed; see <see cref="ToolsUnavailableException.IsCauseOf"/> for programs that could not be installed.
    /// </exception>
    Task<LinkContent> FetchAsync(LinkParseResult.Valid link, CancellationToken cancellationToken);
}

public sealed class LinkAnalyzer : ILinkAnalyzer
{
    private readonly MediaInfoService _mediaInfo;
    private readonly PixeldrainClient _pixeldrain;
    private readonly ToolSetup _tools;
    private readonly ErrorLog _log;

    public LinkAnalyzer(MediaInfoService mediaInfo, PixeldrainClient pixeldrain, ToolSetup tools, ErrorLog log)
    {
        _mediaInfo = mediaInfo;
        _pixeldrain = pixeldrain;
        _tools = tools;
        _log = log;
    }

    public async Task<LinkContent> FetchAsync(LinkParseResult.Valid link, CancellationToken cancellationToken)
    {
        try
        {
            return link.Target.Kind switch
            {
                LinkTargetKind.PixeldrainFile =>
                    new LinkContent.Single(await _pixeldrain.FileAsync(link.Target.Value, cancellationToken).ConfigureAwait(false)),
                LinkTargetKind.PixeldrainList => await _pixeldrain.ListAsync(link.Target.Value, cancellationToken).ConfigureAwait(false),
                _ => new LinkContent.Single(await ExtractAsync(link.Target.Value, cancellationToken).ConfigureAwait(false)),
            };
        }
        catch (AppException e) when (!ToolsUnavailableException.IsCauseOf(e))
        {
            _log.Append(e.Code, "analysis: " + e.Detail, link.Platform);
            throw;
        }
    }

    private async Task<MediaInfo> ExtractAsync(string url, CancellationToken cancellationToken)
    {
        for (var repeated = false; ; repeated = true)
        {
            if (!await _tools.WaitForEngineAsync(cancellationToken).ConfigureAwait(false)) throw ToolsUnavailableException.Create();
            try
            {
                return await _mediaInfo.FetchAsync(url, cancellationToken).ConfigureAwait(false);
            }
            catch (AppException e) when (!repeated && ItemDownloader.MayBeDamagedTool(e))
            {
                if (!await _tools.RepairIfBrokenAsync(cancellationToken).ConfigureAwait(false)) throw;
            }
        }
    }
}
