using System;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// Runs a download from saved extraction info and, when that info may be the reason for a failure, once more from
/// the URL.
/// </summary>
internal static class CachedInfoFallback
{
    internal enum Action
    {
        /// <summary>Unrelated to the saved info: report the error and keep the entry.</summary>
        Surface,

        /// <summary>Report the error, but let a later retry by the user extract again.</summary>
        DiscardAndSurface,

        DiscardAndRetry,
    }

    /// <param name="cachedInfo">Saved info file, or null to run from the URL straight away, without a second run.</param>
    /// <param name="discard">Removes the saved info.</param>
    /// <param name="attempt">One run, from the given file or from the URL when null.</param>
    /// <param name="cancellationToken">When cancelled, a failure is only a consequence of that.</param>
    public static async Task<T> RunAsync<T>(
        string? cachedInfo,
        Action<AppException> discard,
        Func<string?, Task<T>> attempt,
        CancellationToken cancellationToken)
    {
        if (cachedInfo != null)
        {
            try
            {
                return await attempt(cachedInfo).ConfigureAwait(false);
            }
            catch (AppException e) when (!cancellationToken.IsCancellationRequested && ActionFor(e) != Action.Surface)
            {
                discard(e);
                if (ActionFor(e) != Action.DiscardAndRetry) throw;
            }
        }

        return await attempt(null).ConfigureAwait(false);
    }

    /// <summary>
    /// Retrying is the default because stale info fails in many ways: 403, 404 or 410, a missing format, unreadable
    /// JSON, ffmpeg rejecting an expired stream. The exceptions:
    /// no space left, where a new extraction cannot help; and no connection or a timeout without an HTTP status,
    /// where yt-dlp has already retried and a second run would only delay the error. In the last case the entry is
    /// still dropped, because it may point at a dead media server.
    /// </summary>
    internal static Action ActionFor(AppException error)
    {
        switch (error.Code)
        {
            case ErrorCode.NoSpace:
                return Action.Surface;
            case ErrorCode.Network:
            case ErrorCode.Timeout:
                var hasStatus = error.Detail?.IndexOf("HTTP Error", StringComparison.OrdinalIgnoreCase) >= 0;
                return hasStatus ? Action.DiscardAndRetry : Action.DiscardAndSurface;
            default:
                return Action.DiscardAndRetry;
        }
    }
}
