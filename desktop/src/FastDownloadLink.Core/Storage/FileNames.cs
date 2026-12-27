using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text.RegularExpressions;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Storage;

/// <summary>Pure helpers for the names of saved files.</summary>
public static class FileNames
{
    /// <summary>In code points, quality suffix included.</summary>
    public const int MaxBaseLength = 120;

    /// <summary>In UTF-8 bytes. Keeps the file copyable to file systems that allow 255 bytes per name.</summary>
    public const int MaxBaseBytes = 200;

    /// <summary>Longest full path that every program can open.</summary>
    private const int MaxPathLength = 259;

    private const int MaxNameLength = 255;

    /// <summary>Room for " (999)" before the extension.</summary>
    private const int CounterReserve = 6;

    /// <summary>Room for a numbered sub-folder: "99\".</summary>
    private const int SubfolderReserve = 3;

    /// <summary>Same for every part, so ".part1.rar" and ".part10.rar" are shortened at the same place.</summary>
    private const int ArchiveSuffixReserve = 16;

    private const string Fallback = "video";

    private static readonly Regex Illegal = new(@"[/\\:*?""<>|\p{Cc}]", RegexOptions.CultureInvariant);

    /// <summary>Invisible format characters: bidi overrides such as U+202E, zero-width marks.</summary>
    private static readonly Regex FormatCharacters = new(@"\p{Cf}", RegexOptions.CultureInvariant);

    private static readonly Regex Spaces = new(@"\s+", RegexOptions.CultureInvariant);

    /// <summary>What Windows and people take for an extension. "Vol 1.2" and "Mr. Name" have none.</summary>
    private static readonly Regex Extension = new(@"\.(?<ext>(?![0-9]+\z)[A-Za-z0-9]+)\z", RegexOptions.CultureInvariant);

    private static readonly HashSet<string> DeviceNames = new(
        new[] { "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$" }
            .Concat("123456789¹²³".SelectMany(digit => new[] { "COM" + digit, "LPT" + digit })),
        StringComparer.OrdinalIgnoreCase);

    public static string QualityLabel(FormatChoice choice) => choice switch
    {
        FormatChoice.Video video => video.Height.ToString(CultureInfo.InvariantCulture) + "p",
        FormatChoice.Audio { Container: AudioContainer.M4a } => "M4A",
        FormatChoice.Audio => "MP3",
        _ => "Original",
    };

    /// <summary>
    /// File name without extension: "title [quality]", or only the title for Original, where a trailing
    /// ".<paramref name="ext"/>" is dropped so the extension is not repeated. At most <see cref="MaxBaseLength"/> code
    /// points and <see cref="MaxBaseBytes"/> UTF-8 bytes.
    /// </summary>
    public static string BaseName(string title, FormatChoice choice, string ext = "") => BaseName(title, choice, ext, int.MaxValue);

    /// <summary>
    /// Complete name of a video or audio file in <paramref name="folder"/>, valid on Windows and not taken yet:
    /// " (1)", " (2)"… is added while <paramref name="exists"/> returns true.
    /// </summary>
    public static string MediaFileName(string folder, string title, FormatChoice choice, string ext, Func<string, bool> exists)
    {
        var dotExt = ext.Trim().Length == 0 ? "" : "." + ext;
        var room = NameRoom(folder) - dotExt.Length - CounterReserve;
        var name = BaseName(title, choice, ext, room).TrimEnd('.', ' ');
        if (name.Length == 0) name = Fallback;
        return Unique(AvoidDeviceName(name), ext, exists);
    }

    /// <summary>
    /// Name of an archive in <paramref name="folder"/>: the original name after <see cref="Clean"/>, except that device
    /// names get a leading '_' and the part before the suffix is cut when the full path would be too long.
    /// </summary>
    public static string ArchiveFileName(string folder, string originalName)
    {
        var name = Clean(originalName);
        if (name.Length == 0) name = "archive";
        name = AvoidDeviceName(name);
        var (stem, suffix) = ArchiveNames.Split(name);
        // Depends on the stem only, never on the length of this part's suffix.
        var room = NameRoom(folder) - SubfolderReserve - Math.Max(ArchiveSuffixReserve, suffix.Length);
        stem = Cut(stem, int.MaxValue, int.MaxValue, Math.Max(room, 1));
        return suffix.Length == 0 ? stem.TrimEnd('.', ' ') : stem + suffix;
    }

    /// <summary>
    /// Name of a video or audio file that keeps the name it has at the source, with the same exceptions as
    /// <see cref="ArchiveFileName"/>; " (1)", " (2)"… is added while <paramref name="exists"/> returns true.
    /// The result always ends with a media extension, so it can never be a program.
    /// </summary>
    /// <param name="mediaExt">Added when the name does not end with a media extension.</param>
    public static string OriginalFileName(string folder, string originalName, string mediaExt, Func<string, bool> exists)
    {
        var name = Clean(originalName);
        var ext = ExtensionOf(name);
        if (MediaExtensions.IsMedia(ext)) name = name.Substring(0, name.Length - ext.Length - 1);
        else ext = mediaExt;
        if (name.Length == 0) name = Fallback;
        var room = NameRoom(folder) - ext.Length - 1 - CounterReserve;
        return Unique(Cut(AvoidDeviceName(name), int.MaxValue, int.MaxValue, Math.Max(room, 1)), ext, exists);
    }

    /// <summary>
    /// The name as Windows can store and show it: illegal characters become '_', invisible format characters disappear,
    /// and so do trailing dots and spaces. Every part of a set is changed in the same way.
    /// </summary>
    public static string Clean(string name) => FormatCharacters.Replace(Illegal.Replace(name, "_"), "").TrimEnd('.', ' ');

    /// <summary>Extension without dot of a cleaned name, or empty.</summary>
    public static string ExtensionOf(string name) => Extension.Match(name).Groups["ext"].Value;

    /// <summary>
    /// Whether the app may start the default program for the file: only for media and archives, never for something that
    /// Windows would run.
    /// </summary>
    public static bool CanOpen(string path)
    {
        var name = path.Substring(path.LastIndexOfAny(new[] { '\\', '/' }) + 1);
        if (name.IndexOf(':') >= 0) return false; // A stream inside of another file.
        return MediaExtensions.IsMedia(ExtensionOf(name)) || ArchiveNames.HasArchiveSuffix(name);
    }

    /// <summary>
    /// Sub-folder that has no file with the name yet: null for the download folder itself, else "1", "2"… An archive
    /// is never renamed, because the parts of a set find each other by name.
    /// </summary>
    /// <param name="existsIn">Whether the name is taken in the download folder (null) or in a sub-folder.</param>
    public static string? ArchiveSubfolder(Func<string?, bool> existsIn)
    {
        string? folder = null;
        for (var n = 1; existsIn(folder); n++) folder = n.ToString(CultureInfo.InvariantCulture);
        return folder;
    }

    /// <summary>Whether the saved file is audio. Original follows the extension of the downloaded file.</summary>
    public static bool IsAudioOutput(FormatChoice choice, string ext) => choice switch
    {
        FormatChoice.Audio => true,
        FormatChoice.Video => false,
        _ => MediaExtensions.IsAudio(ext),
    };

    /// <summary>
    /// Extension of the saved file. yt-dlp's placeholders for a container it could not identify become the most
    /// common container of that kind, so the file still opens.
    /// </summary>
    public static string SavedExtension(string ext)
    {
        var lower = ext.ToLowerInvariant();
        return lower switch
        {
            "unknown_video" => "mp4",
            "unknown_audio" => "mp3",
            _ => lower,
        };
    }

    /// <summary>Adds " (1)", " (2)"… until <paramref name="exists"/> returns false.</summary>
    public static string Unique(string baseName, string ext, Func<string, bool> exists)
    {
        var dotExt = ext.Trim().Length == 0 ? "" : "." + ext;
        var candidate = baseName + dotExt;
        for (var n = 1; exists(candidate); n++)
        {
            candidate = baseName + " (" + n.ToString(CultureInfo.InvariantCulture) + ")" + dotExt;
        }

        return candidate;
    }

    private static string BaseName(string title, FormatChoice choice, string ext, int maxLength)
    {
        var isOriginal = choice == FormatChoice.Original;
        var suffix = isOriginal ? "" : " [" + QualityLabel(choice) + "]";
        var cleaned = Spaces.Replace(title, " "); // Newlines and tabs become plain spaces first.
        cleaned = FormatCharacters.Replace(Illegal.Replace(cleaned, "_"), "").Trim();
        if (isOriginal && ext.Trim().Length > 0 && cleaned.EndsWith("." + ext, StringComparison.OrdinalIgnoreCase))
        {
            cleaned = cleaned.Substring(0, cleaned.Length - ext.Length - 1).TrimEnd();
        }

        cleaned = cleaned.TrimStart('.');
        if (string.IsNullOrWhiteSpace(cleaned)) cleaned = Fallback;
        cleaned = Cut(
            cleaned,
            MaxBaseLength - suffix.Length,
            MaxBaseBytes - suffix.Length, // The suffix is ASCII.
            Math.Max(maxLength - suffix.Length, 1)).TrimEnd();
        return (cleaned.Length == 0 ? Fallback : cleaned) + suffix;
    }

    private static int NameRoom(string folder) => Math.Min(MaxNameLength, MaxPathLength - folder.TrimEnd('\\', '/').Length - 1);

    /// <summary>Windows reserves device names with any extension: "con.txt" and "CON .tar.gz" are both the console.</summary>
    private static string AvoidDeviceName(string name)
    {
        var firstPart = name.Split('.')[0].TrimEnd(' ');
        return DeviceNames.Contains(firstPart) ? "_" + name : name;
    }

    /// <summary>Longest prefix within all three limits that does not split a surrogate pair.</summary>
    private static string Cut(string text, int maxCodePoints, int maxUtf8Bytes, int maxLength)
    {
        var i = 0;
        var count = 0;
        var bytes = 0;
        while (i < text.Length)
        {
            var size = char.IsSurrogatePair(text, i) ? 2 : 1;
            bytes += Utf8Length(text[i], size);
            count++;
            if (count > maxCodePoints || bytes > maxUtf8Bytes || i + size > maxLength) break;
            i += size;
        }

        return text.Substring(0, i);
    }

    /// <summary>A lone surrogate is written as U+FFFD, which takes 3 bytes.</summary>
    private static int Utf8Length(char first, int size) => size == 2 ? 4 : first < 0x80 ? 1 : first < 0x800 ? 2 : 3;
}
