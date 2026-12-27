using System;
using System.Collections.Generic;
using System.Linq;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// Maps yt-dlp stderr to an <see cref="ErrorCode"/>. The rules are ordered, case-insensitive "contains" checks; the
/// first match wins. When the text has <c>ERROR:</c> lines only those are matched, so an unrelated warning cannot
/// change the result.
/// </summary>
public static class YtDlpErrorMapper
{
    public const int MaxDetailLength = 2048;

    private static readonly KeyValuePair<ErrorCode, string[]>[] Rules =
    {
        Rule(ErrorCode.NoSpace, "No space left on device", "Errno 28", "WinError 112]"),
        Rule(ErrorCode.StoragePermissionDenied, "WinError 5]"),
        Rule(ErrorCode.UnsupportedUrl, "Unsupported URL"),
        Rule(ErrorCode.DrmProtected, "DRM"),
        Rule(
            ErrorCode.LiveNotSupported,
            "is live",
            "live event",
            "Premieres in",
            "This live event will begin",
            "is_upcoming"),
        Rule(
            ErrorCode.LoginRequired,
            "Sign in to confirm",
            "confirm you're not a bot",
            "confirm you’re not a bot",
            "login required",
            "log in",
            "requires authentication",
            "rate-limit reached or login required",
            "--cookies",
            "age-restricted",
            "inappropriate for some users",
            "You need to log in"),
        Rule(
            ErrorCode.PrivateOrRemoved,
            "Private video",
            "This video is private",
            "Video unavailable",
            "has been removed",
            "does not exist",
            "account has been terminated",
            "This post is unavailable",
            "HTTP Error 404",
            "HTTP Error 410"),
        Rule(
            ErrorCode.GeoBlocked,
            "not available in your country",
            "geo restrict",
            "blocked it in your country",
            "not made this video available in your country"),
        Rule(ErrorCode.Timeout, "timed out", "Read timed out", "TimeoutError", "WinError 10060]"),
        Rule(
            ErrorCode.Network,
            "Unable to download webpage",
            "Failed to resolve",
            "Name or service not known",
            "Temporary failure in name resolution",
            "Network is unreachable",
            "Connection refused",
            "Connection reset",
            "Remote end closed connection",
            "getaddrinfo failed",
            "SSLError",
            "HTTP Error 5",
            // The text after a Windows error number is in the display language: match the number.
            "WinError 10051]",
            "WinError 10053]",
            "WinError 10054]",
            "WinError 10061]",
            "WinError 10065]"),
        Rule(
            ErrorCode.PostprocessError,
            "Postprocessing",
            "ffmpeg exited with code",
            "Conversion failed",
            "Error opening output",
            "Invalid data found when processing input",
            // A finished file is held open by another program, usually an antivirus scan.
            "WinError 32]"),
        Rule(
            ErrorCode.ExtractorError,
            "Unable to extract",
            "Unable to parse",
            "nsig extraction failed",
            "Signature extraction failed",
            "Requested format is not available",
            "Got error: KeyError",
            "please report this issue",
            "ExtractorError",
            "No video formats found",
            "JavaScript runtime"),
    };

    private static readonly string[] RateLimitPatterns =
    {
        "HTTP Error 429",
        "Too Many Requests",
        "HTTP Error 403",
        "Unsupported URL",
    };

    /// <param name="message">The stderr text.</param>
    /// <param name="rateLimitSignals">
    /// The source answers limited downloads with 403, 429 or a page instead of the file, so those map to
    /// <see cref="ErrorCode.RateLimited"/>. When false, rate limiting is not considered at all.
    /// </param>
    public static ErrorCode Map(string? message, bool rateLimitSignals = false)
    {
        if (string.IsNullOrWhiteSpace(message)) return ErrorCode.Unknown;
        var text = ErrorLines(message!);
        if (rateLimitSignals && RateLimitPatterns.Any(pattern => Contains(text, pattern))) return ErrorCode.RateLimited;
        foreach (var rule in Rules)
        {
            if (rule.Value.Any(pattern => Contains(text, pattern))) return rule.Key;
        }

        return ErrorCode.Unknown;
    }

    /// <summary>Shortens a raw log. Keeps the tail, where yt-dlp prints the ERROR line.</summary>
    public static string? Shorten(string? message, int maxLength = MaxDetailLength)
    {
        if (message == null) return null;
        var trimmed = message.Trim();
        return trimmed.Length <= maxLength ? trimmed : "…" + trimmed.Substring(trimmed.Length - (maxLength - 1));
    }

    private static string ErrorLines(string message)
    {
        var lines = message
            .Split(new[] { "\r\n", "\n", "\r" }, StringSplitOptions.None)
            .Where(line => line.TrimStart().StartsWith("ERROR:", StringComparison.Ordinal))
            .ToList();
        return lines.Count == 0 ? message : string.Join("\n", lines);
    }

    private static bool Contains(string text, string pattern) => text.IndexOf(pattern, StringComparison.OrdinalIgnoreCase) >= 0;

    private static KeyValuePair<ErrorCode, string[]> Rule(ErrorCode code, params string[] patterns) => new(code, patterns);
}
