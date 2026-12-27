using System;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Engine;

/// <summary>Analyses a link for the preview.</summary>
public sealed class MediaInfoService
{
    private readonly YtDlpRunner _runner;
    private readonly InfoJsonCache _infoCache;
    private readonly Func<string, IReadOnlyList<ExtractionAttempts.Attempt>> _attemptsFor;

    public MediaInfoService(YtDlpRunner runner, InfoJsonCache infoCache)
        : this(runner, infoCache, ExtractionAttempts.ForUrl)
    {
    }

    internal MediaInfoService(
        YtDlpRunner runner, InfoJsonCache infoCache, Func<string, IReadOnlyList<ExtractionAttempts.Attempt>> attemptsFor)
    {
        _runner = runner;
        _infoCache = infoCache;
        _attemptsFor = attemptsFor;
    }

    /// <summary>Every attempt has its own time limit, so callers must not add one.</summary>
    /// <param name="url">Normalized link; the same text must be used for the download to find the saved info.</param>
    /// <exception cref="AppException"/>
    public Task<MediaInfo> FetchAsync(string url, CancellationToken cancellationToken)
    {
        var attempts = _attemptsFor(url);
        return ExtractionAttempts.RunAsync(
            attempts,
            attempt => FetchAsync(url, attempt, isLast: attempt == attempts[attempts.Count - 1], cancellationToken),
            cancellationToken);
    }

    private async Task<MediaInfo> FetchAsync(
        string url, ExtractionAttempts.Attempt attempt, bool isLast, CancellationToken cancellationToken)
    {
        string output;
        using (var limit = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken))
        {
            limit.CancelAfter(attempt.InfoTimeLimit);
            try
            {
                output = await _runner.ReadInfoAsync(url, attempt.Options, limit.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
            {
                throw new AppException(ErrorCode.Timeout, "no result after " + attempt.InfoTimeLimit.TotalSeconds + " s");
            }
        }

        var json = YtDlpInfoParser.JsonDocument(output);
        // Playlists and live streams throw here, so only downloadable media is saved.
        var info = YtDlpInfoParser.Parse(json, url);
        if (!isLast) ExtractionAttempts.RequireFormats(info);
        cancellationToken.ThrowIfCancellationRequested();
        _infoCache.Put(url, json);
        return info;
    }
}
