using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Threading;

namespace FastDownloadLink.Core.Tools;

/// <summary>Unpacks a zip file without ever writing outside the target folder.</summary>
internal static class ZipExtractor
{
    public const long DefaultMaxBytes = 500L * 1024 * 1024;

    private const int MaxEntries = 10_000;

    /// <param name="maxBytes">Limit for the unpacked content; the sizes stated in the archive are not trusted.</param>
    /// <exception cref="InvalidDataException">Damaged, too large, or an entry points outside the folder.</exception>
    public static void Extract(string zipPath, string directory, CancellationToken cancellationToken, long maxBytes = DefaultMaxBytes)
    {
        using var stream = new FileStream(zipPath, FileMode.Open, FileAccess.Read, FileShare.Read);
        using var archive = new ZipArchive(stream, ZipArchiveMode.Read);
        // All names are checked before the first file is written.
        var targets = TargetPaths(archive, directory);
        Directory.CreateDirectory(directory);
        var buffer = new byte[81920];
        for (var i = 0; i < targets.Count; i++)
        {
            var entry = archive.Entries[i];
            if (entry.FullName.EndsWith("/", StringComparison.Ordinal) || entry.FullName.EndsWith("\\", StringComparison.Ordinal))
            {
                Directory.CreateDirectory(targets[i]);
                continue;
            }

            Directory.CreateDirectory(Path.GetDirectoryName(targets[i])!);
            using var source = entry.Open();
            using var target = new FileStream(targets[i], FileMode.CreateNew, FileAccess.Write, FileShare.None);
            int read;
            while ((read = source.Read(buffer, 0, buffer.Length)) > 0)
            {
                cancellationToken.ThrowIfCancellationRequested();
                maxBytes -= read;
                if (maxBytes < 0) throw new InvalidDataException("The unpacked archive is too large.");
                target.Write(buffer, 0, read);
            }
        }
    }

    private static List<string> TargetPaths(ZipArchive archive, string directory)
    {
        try
        {
            if (archive.Entries.Count > MaxEntries) throw new InvalidDataException("The archive has too many entries.");
            return archive.Entries.Select(entry => TargetPath(directory, entry.FullName)).ToList();
        }
        catch (ArgumentException e)
        {
            // Thrown by .NET Framework while it reads names with characters that Windows does not allow.
            throw new InvalidDataException("Invalid name in the archive.", e);
        }
    }

    /// <summary>Full path of an entry.</summary>
    /// <exception cref="InvalidDataException">The entry is not a plain relative path inside the folder.</exception>
    internal static string TargetPath(string directory, string entryName)
    {
        var parts = entryName.Replace('\\', '/').TrimEnd('/').Split('/');
        // An empty part is a leading or doubled separator; a colon is a drive or an alternate data stream.
        if (entryName.IndexOfAny(Path.GetInvalidPathChars()) < 0 && parts.All(IsPlainName))
        {
            var root = Path.GetFullPath(directory).TrimEnd('\\') + "\\";
            var path = Path.GetFullPath(root + string.Join("\\", parts));
            // Device names such as "NUL" are resolved to a path outside of every folder.
            if (path.StartsWith(root, StringComparison.OrdinalIgnoreCase)) return path;
        }

        throw new InvalidDataException("Unsafe path in the archive.");
    }

    private static bool IsPlainName(string part) =>
        part.Length > 0 && part.IndexOf(':') < 0 && !part.EndsWith(".", StringComparison.Ordinal) && !part.EndsWith(" ", StringComparison.Ordinal);
}
