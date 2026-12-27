using System;
using System.Text.RegularExpressions;

namespace FastDownloadLink.Core.Tools;

/// <summary>One file of a fixed version with its expected content.</summary>
internal sealed class PinnedFile
{
    public PinnedFile(string version, string url, long size, string sha256)
    {
        Version = version;
        Url = new Uri(url);
        Size = size;
        Sha256 = sha256;
    }

    public string Version { get; }

    public Uri Url { get; }

    public long Size { get; }

    /// <summary>Lower-case hexadecimal.</summary>
    public string Sha256 { get; }
}

/// <summary>
/// Where the helper programs come from. The pinned SHA-256 values are the ones GitHub publishes for the release
/// files (field <c>digest</c> of <c>https://api.github.com/repos/{owner}/{repo}/releases/tags/{tag}</c>), read on
/// 2026-12-25. Change version, URL, size and hash together.
/// </summary>
internal sealed class ToolManifest
{
    public const string YtDlpArchive = "yt-dlp_win.zip";
    public const string YtDlpChecksums = "SHA2-256SUMS";

    private static readonly Regex YtDlpTag = new(@"\A[0-9]{4}\.[0-9]{2}\.[0-9]{2}(?:\.[0-9]{1,6})?\z", RegexOptions.CultureInvariant);

    public static readonly ToolManifest Default = new(
        new Uri("https://github.com/yt-dlp/yt-dlp/releases/"),
        ffmpeg: new PinnedFile(
            "9.1",
            "https://github.com/GyanD/codexffmpeg/releases/download/9.1/ffmpeg-9.1-essentials_build.7z",
            36_671_021,
            "835b9a733445ba7a56a37a26cf7bde84e2f3ce7da2a8ec984276bb2abb1b922c"),
        quickJs: new PinnedFile(
            "0.19.0",
            "https://github.com/quickjs-ng/quickjs/releases/download/v0.19.0/qjs-windows-x86_64.exe",
            1_979_896,
            "b1315b129faab4fd7fa466946289f33446917476e86cbb5ad523124318e6628c"),
        sevenZip: new PinnedFile(
            "26.06",
            "https://github.com/ip7z/7zip/releases/download/26.06/7zr.exe",
            600_064,
            "e80db2dad715a6c5adabe292d31ed54e11f4e9b99ca349827b50573b175891bc"));

    private readonly Uri _ytDlpReleases;

    public ToolManifest(Uri ytDlpReleases, PinnedFile ffmpeg, PinnedFile quickJs, PinnedFile sevenZip)
    {
        _ytDlpReleases = ytDlpReleases;
        Ffmpeg = ffmpeg;
        QuickJs = quickJs;
        SevenZip = sevenZip;
    }

    /// <summary>7z archive with ffmpeg.exe and ffprobe.exe.</summary>
    public PinnedFile Ffmpeg { get; }

    public PinnedFile QuickJs { get; }

    /// <summary>Unpacks the ffmpeg archive.</summary>
    public PinnedFile SevenZip { get; }

    /// <summary>Redirects to the page of the newest stable release.</summary>
    public Uri YtDlpLatest => new(_ytDlpReleases, "latest");

    public Uri YtDlpFile(string tag, string fileName) => new(_ytDlpReleases, "download/" + tag + "/" + fileName);

    /// <summary>The tag of a release page, or null when it is not a yt-dlp version. The result is safe in a path.</summary>
    public static string? TagOf(Uri releasePage)
    {
        var tag = releasePage.Segments[releasePage.Segments.Length - 1];
        return IsYtDlpVersion(tag) ? tag : null;
    }

    public static bool IsYtDlpVersion(string? text) => text != null && YtDlpTag.IsMatch(text);

    /// <summary>The hash of one file in the output format of <c>sha256sum</c>, or null when it is not listed.</summary>
    public static string? FindChecksum(string checksums, string fileName)
    {
        foreach (var line in checksums.Split('\n'))
        {
            var match = Regex.Match(line.TrimEnd('\r'), @"\A([0-9a-fA-F]{64}) [ *](.+)\z", RegexOptions.CultureInvariant);
            if (match.Success && string.Equals(match.Groups[2].Value, fileName, StringComparison.Ordinal))
            {
                return match.Groups[1].Value.ToLowerInvariant();
            }
        }

        return null;
    }
}
