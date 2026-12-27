using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Links;

/// <summary>Extracts and normalises the first supported URL of a text. No network access.</summary>
public static class LinkParser
{
    private const string PixeldrainHost = "pixeldrain.com";
    private const string PixeldrainBase = "https://pixeldrain.com";

    /// <summary>
    /// URL characters are limited to ASCII so text glued to a link ("…/abc/，xem") is not swallowed. Must stay outside
    /// of ignore-case groups: there the range also excludes 'i' and 'k', the lower case of U+0130 and U+212A.
    /// </summary>
    private const string UrlCharacter = @"[^\s<>""'`{}|\\^\[\]\u0080-\uFFFF]";

    private static readonly Regex SchemeUrl = new("(?i:https?)://" + UrlCharacter + "+", RegexOptions.CultureInvariant);

    private static readonly Regex BareHostUrl = new(
        @"(?<![\w.@/-])(?i:(?:(?:www|m|mobile|music|vm|vt|web)\.)?" +
        @"(?:youtube\.com|youtu\.be|tiktok\.com|twitter\.com|x\.com|instagram\.com|facebook\.com|fb\.watch|pixeldrain\.com))" +
        "/" + UrlCharacter + "*",
        RegexOptions.CultureInvariant);

    private static readonly Regex PixeldrainId = new(@"\A[A-Za-z0-9]+\z", RegexOptions.CultureInvariant);

    private const string TrailingPunctuation = ".,;:!?]}>'\"…»”’。，！？）】」』";

    private static readonly HashSet<string> TrackingParameters = new(StringComparer.Ordinal)
    {
        "si", "feature", "igsh", "igshid", "fbclid", "mibextid", "_t", "_r",
    };

    private static readonly HashSet<string> XTrackingParameters = new(StringComparer.Ordinal) { "s", "t", "ref_src" };

    private static readonly KeyValuePair<string, Platform>[] Hosts =
    {
        new("youtube.com", Platform.YouTube),
        new("youtu.be", Platform.YouTube),
        new("tiktok.com", Platform.TikTok),
        new("twitter.com", Platform.X),
        new("x.com", Platform.X),
        new("instagram.com", Platform.Instagram),
        new("facebook.com", Platform.Facebook),
        new("fb.watch", Platform.Facebook),
    };

    /// <param name="text">Typed or received text.</param>
    /// <param name="fromShare">
    /// The text was received (clipboard, drop) rather than typed: a text without URL then gives
    /// <see cref="LinkParseResult.NoUrlFound"/> instead of <see cref="LinkParseResult.Invalid"/>.
    /// </param>
    public static LinkParseResult Parse(string text, bool fromShare)
    {
        foreach (var source in Candidates(text))
        {
            var url = RawUrl.TryParse(source);
            if (url != null) return Classify(url, source);
        }

        return fromShare ? new LinkParseResult.NoUrlFound() : new LinkParseResult.Invalid();
    }

    private static LinkParseResult Classify(RawUrl url, string source)
    {
        var host = url.Host.ToLowerInvariant();
        if (host.StartsWith("www.", StringComparison.Ordinal)) host = host.Substring(4);
        var platform = PlatformForHost(host);
        if (platform == Platform.YouTube && IsPurePlaylist(url)) return new LinkParseResult.PlaylistNotSupported(source);
        if (platform == Platform.Pixeldrain) return ParsePixeldrain(url, source);
        var normalized = Normalize(url, platform);
        return new LinkParseResult.Valid(source, normalized, platform, new LinkTarget(LinkTargetKind.Engine, normalized));
    }

    /// <summary>URLs with a scheme plus scheme-less links of the main hosts, in text order.</summary>
    private static IEnumerable<string> Candidates(string text)
    {
        var found = new List<(int Start, int Length, string Url)>();
        foreach (Match match in SchemeUrl.Matches(text)) found.Add((match.Index, match.Length, match.Value));
        foreach (Match match in BareHostUrl.Matches(text))
        {
            // Skip matches that are part of a URL already found with a scheme.
            var inside = found.Any(f => match.Index >= f.Start && match.Index < f.Start + f.Length);
            if (!inside) found.Add((match.Index, match.Length, "https://" + match.Value));
        }

        return found.OrderBy(f => f.Start).Select(f => TrimTrailing(f.Url));
    }

    private static string TrimTrailing(string url)
    {
        var end = url.Length;
        while (end > 0)
        {
            var c = url[end - 1];
            var strip = TrailingPunctuation.IndexOf(c) >= 0 || (c == ')' && url.IndexOf('(', 0, end) < 0);
            if (!strip) break;
            end--;
        }

        return url.Substring(0, end);
    }

    /// <summary>
    /// <c>/u/&lt;id&gt;</c> and <c>/api/file/&lt;id&gt;[/info]</c> are files, <c>/l/&lt;id&gt;</c> is a list. Query and
    /// fragment are dropped. A known prefix without a valid id is invalid; any other path is unsupported.
    /// </summary>
    private static LinkParseResult ParsePixeldrain(RawUrl url, string source)
    {
        var segments = url.Path.Split(new[] { '/' }, StringSplitOptions.RemoveEmptyEntries);
        var first = segments.FirstOrDefault();
        if (first == "u" && segments.Length <= 2) return PixeldrainResult(source, segments.ElementAtOrDefault(1), isList: false);
        if (first == "l" && segments.Length <= 2) return PixeldrainResult(source, segments.ElementAtOrDefault(1), isList: true);
        if (first == "api" && segments.Length >= 2 && segments[1] == "file")
        {
            if (segments.Length <= 3) return PixeldrainResult(source, segments.ElementAtOrDefault(2), isList: false);
            if (segments.Length == 4 && segments[3] == "info") return PixeldrainResult(source, segments[2], isList: false);
        }

        return new LinkParseResult.Unsupported(source, Platform.Pixeldrain);
    }

    private static LinkParseResult PixeldrainResult(string source, string? id, bool isList)
    {
        if (id == null || !PixeldrainId.IsMatch(id)) return new LinkParseResult.Invalid();
        return isList
            ? new LinkParseResult.Valid(
                source, PixeldrainBase + "/l/" + id, Platform.Pixeldrain, new LinkTarget(LinkTargetKind.PixeldrainList, id))
            : new LinkParseResult.Valid(
                source, PixeldrainBase + "/u/" + id, Platform.Pixeldrain, new LinkTarget(LinkTargetKind.PixeldrainFile, id));
    }

    private static bool IsPurePlaylist(RawUrl url)
    {
        if (!url.Path.TrimEnd('/').Equals("/playlist", StringComparison.OrdinalIgnoreCase)) return false;
        var names = QueryParts(url).Select(part => NameOf(part).ToLowerInvariant()).ToList();
        return names.Contains("list") && !names.Contains("v");
    }

    private static string Normalize(RawUrl url, Platform platform)
    {
        var kept = QueryParts(url).Where(part => !IsTracking(NameOf(part), platform)).ToList();
        var result = new StringBuilder().Append(url.Scheme).Append("://").Append(url.Authority).Append(url.Path);
        if (kept.Count > 0) result.Append('?').Append(string.Join("&", kept));
        return result.ToString();
    }

    private static bool IsTracking(string rawName, Platform platform)
    {
        var name = rawName.ToLowerInvariant();
        if (TrackingParameters.Contains(name) || name.StartsWith("utm_", StringComparison.Ordinal)) return true;
        // X share links add ?s=20&t=<token>; on YouTube `t` is the start time and must stay.
        return platform == Platform.X && XTrackingParameters.Contains(name);
    }

    private static string[] QueryParts(RawUrl url) =>
        (url.Query ?? "").Split(new[] { '&' }, StringSplitOptions.RemoveEmptyEntries);

    private static string NameOf(string queryPart)
    {
        var equals = queryPart.IndexOf('=');
        return equals < 0 ? queryPart : queryPart.Substring(0, equals);
    }

    /// <summary>
    /// Exact host or any subdomain. Pixeldrain is matched on the exact host only; its subdomains are ordinary links.
    /// </summary>
    /// <param name="host">Lower-case, without "www.".</param>
    private static Platform PlatformForHost(string host)
    {
        if (host == PixeldrainHost) return Platform.Pixeldrain;
        foreach (var entry in Hosts)
        {
            if (host == entry.Key || host.EndsWith("." + entry.Key, StringComparison.Ordinal)) return entry.Value;
        }

        return Platform.Other;
    }
}
