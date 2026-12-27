using System;

namespace FastDownloadLink.Core.Links;

/// <summary>
/// Splits an http(s) URL without changing a single character. <see cref="Uri"/> is not used because it rewrites
/// escapes, dot segments, default ports and the case of the host.
/// </summary>
internal sealed class RawUrl
{
    private RawUrl(string scheme, string authority, string host, string path, string? query)
    {
        Scheme = scheme;
        Authority = authority;
        Host = host;
        Path = path;
        Query = query;
    }

    /// <summary>Lower-case.</summary>
    public string Scheme { get; }

    /// <summary>User info, host and port as written.</summary>
    public string Authority { get; }

    /// <summary>As written.</summary>
    public string Host { get; }

    /// <summary>Empty or starting with '/'.</summary>
    public string Path { get; }

    /// <summary>Without '?'; null when the URL has none.</summary>
    public string? Query { get; }

    /// <returns>Null when the URL is malformed or has no usable host.</returns>
    public static RawUrl? TryParse(string url)
    {
        var schemeEnd = url.IndexOf("://", StringComparison.Ordinal);
        if (schemeEnd < 0) return null;
        var scheme = url.Substring(0, schemeEnd).ToLowerInvariant();
        if (scheme != "http" && scheme != "https") return null;
        if (!HasLegalCharacters(url)) return null;

        var rest = url.Substring(schemeEnd + 3);
        var fragment = rest.IndexOf('#');
        if (fragment >= 0)
        {
            if (rest.IndexOf('#', fragment + 1) >= 0) return null;
            rest = rest.Substring(0, fragment);
        }

        string? query = null;
        var queryStart = rest.IndexOf('?');
        if (queryStart >= 0)
        {
            query = rest.Substring(queryStart + 1);
            rest = rest.Substring(0, queryStart);
        }

        var pathStart = rest.IndexOf('/');
        var authority = pathStart < 0 ? rest : rest.Substring(0, pathStart);
        var path = pathStart < 0 ? "" : rest.Substring(pathStart);
        var host = HostOf(authority);
        return host == null ? null : new RawUrl(scheme, authority, host, path, query);
    }

    /// <summary>Printable ASCII only, and every '%' starts a two-digit escape.</summary>
    private static bool HasLegalCharacters(string url)
    {
        for (var i = 0; i < url.Length; i++)
        {
            var c = url[i];
            if (c <= ' ' || c >= 0x7F) return false;
            if (c == '%' && !(i + 2 < url.Length && IsHexDigit(url[i + 1]) && IsHexDigit(url[i + 2]))) return false;
        }

        return true;
    }

    private static string? HostOf(string authority)
    {
        var at = authority.IndexOf('@');
        var host = at < 0 ? authority : authority.Substring(at + 1);
        var colon = host.IndexOf(':');
        if (colon >= 0)
        {
            for (var i = colon + 1; i < host.Length; i++)
            {
                if (!IsDigit(host[i])) return null;
            }

            host = host.Substring(0, colon);
        }

        return IsHostName(host) ? host : null;
    }

    /// <summary>At least two labels. The last one starts with a letter, unless the host is an IPv4 address.</summary>
    private static bool IsHostName(string host)
    {
        var labels = host.Split('.');
        if (labels.Length < 2) return false;
        foreach (var label in labels)
        {
            if (label.Length == 0 || label[0] == '-' || label[label.Length - 1] == '-') return false;
            foreach (var c in label)
            {
                if (!IsLetter(c) && !IsDigit(c) && c != '-' && c != '_') return false;
            }
        }

        return IsLetter(labels[labels.Length - 1][0]) || IsIpv4(labels);
    }

    private static bool IsIpv4(string[] labels)
    {
        if (labels.Length != 4) return false;
        foreach (var label in labels)
        {
            if (label.Length > 3) return false;
            var value = 0;
            foreach (var c in label)
            {
                if (!IsDigit(c)) return false;
                value = value * 10 + (c - '0');
            }

            if (value > 255) return false;
        }

        return true;
    }

    private static bool IsDigit(char c) => c >= '0' && c <= '9';

    private static bool IsLetter(char c) => (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');

    private static bool IsHexDigit(char c) => IsDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
}
