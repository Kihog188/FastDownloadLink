using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace FastDownloadLink.Core.Links;

/// <summary>Recognises compressed files and the parts of multi-part sets by name, then by MIME type.</summary>
public static class ArchiveNames
{
    private const string Extensions = "zip|rar|7z|tar|gz|tgz|bz2|xz|zst";

    private const RegexOptions Options = RegexOptions.IgnoreCase | RegexOptions.CultureInvariant;

    /// <summary>".zip", ".part1.rar", ".tar.gz", ".7z.001".</summary>
    private static readonly Regex ArchiveSuffix = new(
        @"(?:\.part[0-9]+)?(?:\.tar)?\.(?<type>" + Extensions + @")(?:\.[0-9]{3})?\z", Options);

    /// <summary>".r00" to ".r99" and ".z01" to ".z99".</summary>
    private static readonly Regex VolumeSuffix = new(@"\.(?:(?<rar>r[0-9]{2})|z(?!00)[0-9]{2})\z", Options);

    /// <summary>Part number of a set whose extension is not an archive one: "x.mkv.001", recognised by MIME type.</summary>
    private static readonly Regex PartNumber = new(@"\.[0-9]{3}\z", RegexOptions.CultureInvariant);

    private static readonly Regex DigitsOnly = new(@"\A[0-9]*\z", RegexOptions.CultureInvariant);

    private static readonly Dictionary<string, string> MimeTypes = new(StringComparer.OrdinalIgnoreCase)
    {
        ["application/zip"] = "ZIP",
        ["application/x-zip"] = "ZIP",
        ["application/x-zip-compressed"] = "ZIP",
        ["application/vnd.rar"] = "RAR",
        ["application/rar"] = "RAR",
        ["application/x-rar"] = "RAR",
        ["application/x-rar-compressed"] = "RAR",
        ["application/x-7z-compressed"] = "7Z",
        ["application/x-tar"] = "TAR",
        ["application/gzip"] = "GZ",
        ["application/x-gzip"] = "GZ",
        ["application/x-compressed-tar"] = "TGZ",
        ["application/x-bzip2"] = "BZ2",
        ["application/x-xz"] = "XZ",
        ["application/zstd"] = "ZST",
        ["application/x-zstd"] = "ZST",
    };

    /// <summary>
    /// "ZIP", "RAR", "7Z"… or null when the file is not a supported archive. The name decides; the MIME type is only
    /// used when the name has no extension. Digits after the last dot ("Vol 1.2") are not an extension.
    /// </summary>
    public static string? TypeOf(string name, string mimeType)
    {
        var volume = VolumeSuffix.Match(name);
        if (volume.Success) return volume.Groups["rar"].Success ? "RAR" : "ZIP";

        var archive = ArchiveSuffix.Match(name);
        if (archive.Success) return archive.Groups["type"].Value.ToUpperInvariant();

        var dot = name.LastIndexOf('.');
        if (dot >= 0 && !DigitsOnly.IsMatch(name.Substring(dot + 1))) return null;

        var mime = mimeType.Split(';')[0].Trim();
        return MimeTypes.TryGetValue(mime, out var type) ? type : null;
    }

    /// <summary>Whether the name ends like a compressed file or one part of a set.</summary>
    public static bool HasArchiveSuffix(string name) => Split(name).Suffix.Length > 0;

    /// <summary>
    /// Splits off everything that identifies the type and the part: "x.tar.gz" gives "x" and ".tar.gz",
    /// "x.part1.rar" gives "x" and ".part1.rar". The suffix is empty when there is none.
    /// </summary>
    public static (string Stem, string Suffix) Split(string name)
    {
        var match = VolumeSuffix.Match(name);
        if (!match.Success) match = ArchiveSuffix.Match(name);
        if (!match.Success) match = PartNumber.Match(name);
        return match.Success ? (name.Substring(0, match.Index), match.Value) : (name, "");
    }
}
