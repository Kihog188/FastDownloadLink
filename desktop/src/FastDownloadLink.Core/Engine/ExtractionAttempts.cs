using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// How often, with which options and for how long a link is extracted. YouTube serves the same video to several kinds
/// of clients. The default ones of yt-dlp need its JavaScript solver, which can take most of a minute, so a client that
/// does without it goes first and the default ones only follow when they may do better.
/// </summary>
internal static class ExtractionAttempts
{
    internal sealed class Attempt
    {
        public Attempt(TimeSpan infoTimeLimit, params string[] options)
        {
            InfoTimeLimit = infoTimeLimit;
            Options = options;
        }

        /// <summary>Limit for reading the media info in this attempt alone; downloads have none.</summary>
        public TimeSpan InfoTimeLimit { get; }

        /// <summary>Added to the yt-dlp arguments.</summary>
        public IReadOnlyList<string> Options { get; }
    }

    private const string FastYouTubeClient = "visionos";
    private const string TooManyRequests = "HTTP Error 429";

    private static readonly TimeSpan TimeLimit = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan SolverTimeLimit = TimeSpan.FromSeconds(90);

    private static readonly Attempt[] YouTube =
    {
        new(TimeLimit, "--extractor-args", "youtube:player_client=" + FastYouTubeClient),
        new(SolverTimeLimit),
    };

    private static readonly Attempt[] Other = { new(TimeLimit) };

    private static readonly Regex YouTubeUrl = new(
        @"^https?://(?:[^/?#@]*\.)?(?:youtube\.com|youtube-nocookie\.com|youtu\.be)(?::[0-9]+)?(?:[/?#]|\z)",
        RegexOptions.CultureInvariant | RegexOptions.IgnoreCase);

    /// <summary>
    /// Answers that are the same for every client. They are looked for in the text because the error code can hide them:
    /// a private video also asks for a login, and a blocked one is also "unavailable".
    /// </summary>
    private static readonly string[] SameForEveryClient =
    {
        TooManyRequests,
        "rate-limited by YouTube",
        "Private video",
        "video is private",
        "has been removed",
        "has been terminated",
        "no longer available",
        "does not exist",
        "in your country",
    };

    /// <summary>In order, never empty.</summary>
    public static IReadOnlyList<Attempt> ForUrl(string url) => YouTubeUrl.IsMatch(url) ? YouTube : Other;

    /// <summary>Runs the attempts until one succeeds.</summary>
    /// <param name="cancellationToken">When cancelled, a failure is only a consequence of that.</param>
    /// <exception cref="AppException">The error of the last attempt that ran.</exception>
    public static async Task<T> RunAsync<T>(
        IReadOnlyList<Attempt> attempts, Func<Attempt, Task<T>> run, CancellationToken cancellationToken)
    {
        for (var i = 0; i < attempts.Count - 1; i++)
        {
            try
            {
                return await run(attempts[i]).ConfigureAwait(false);
            }
            catch (AppException e) when (!cancellationToken.IsCancellationRequested && AnotherClientMayHelp(e))
            {
                // The next attempt decides.
            }
        }

        return await run(attempts[attempts.Count - 1]).ConfigureAwait(false);
    }

    /// <summary>An answer without anything to download counts as a failure while there is another attempt.</summary>
    public static void RequireFormats(MediaInfo info)
    {
        if (!info.Formats.Any(format => format.HasVideo || format.HasAudio))
        {
            throw new AppException(ErrorCode.ExtractorError, "No usable formats");
        }
    }

    public static bool AnotherClientMayHelp(AppException error)
    {
        if (ToolsUnavailableException.IsCauseOf(error)) return false;
        var detail = error.Detail ?? "";
        if (SameForEveryClient.Any(text => Contains(detail, text))) return false;
        switch (error.Code)
        {
            case ErrorCode.ExtractorError:
            case ErrorCode.LoginRequired:
            case ErrorCode.PrivateOrRemoved: // Also "Video unavailable", which can depend on the client.
            case ErrorCode.DrmProtected: // Some clients only get protected formats of a normal video.
            case ErrorCode.Unknown:
                return true;
            case ErrorCode.Network:
            case ErrorCode.Timeout:
                // yt-dlp has already repeated the request. Only a refusal by the server may depend on the client.
                return Contains(detail, "HTTP Error");
            default:
                return false;
        }
    }

    private static bool Contains(string text, string part) => text.IndexOf(part, StringComparison.OrdinalIgnoreCase) >= 0;
}
