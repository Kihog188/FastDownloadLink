using System.Text.RegularExpressions;

namespace FastDownloadLink.Core.Engine;

/// <summary>Prepares program output for the error log.</summary>
internal static class LogText
{
    private static readonly Regex UrlSecrets = new(
        @"(?<scheme>\bhttps?://)(?:[^\s/?#@'""<>]*@)?(?<path>[^\s?#'""<>]*)[?#][^\s'""<>]*"
        + @"|(?<scheme>\bhttps?://)[^\s/?#@'""<>]*@(?<path>[^\s?#'""<>]*)",
        RegexOptions.CultureInvariant | RegexOptions.IgnoreCase);

    /// <summary>Removes user names, queries and fragments of URLs, which can hold access tokens.</summary>
    public static string WithoutUrlSecrets(string text) => UrlSecrets.Replace(text, "${scheme}${path}");
}
