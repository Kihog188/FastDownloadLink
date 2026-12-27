using System;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// Short-lived copies of <c>yt-dlp -J</c> output, so a download started from a preview can skip the extraction
/// (<c>--load-info-json</c>). One file per URL, named after a hash of the URL.
/// <para>
/// The files hold signed media URLs and possibly request headers and cookies: the directory must be private to the
/// user, and the contents must not be logged.
/// </para>
/// <para>The modification time of a file is its creation time according to the clock of this class.</para>
/// </summary>
public sealed class InfoJsonCache
{
    private const string Suffix = ".json";

    /// <summary>
    /// Covers the usual "preview, pick a format, wait for a queue slot". Signed media URLs commonly live for hours,
    /// so a download started from the oldest accepted entry still has most of that time left. Sites with
    /// shorter-lived URLs are covered by <see cref="CachedInfoFallback"/>.
    /// </summary>
    internal static readonly TimeSpan MaxAge = TimeSpan.FromMinutes(30);

    /// <summary>An entry can be 1 MB. An evicted entry only costs a normal extraction.</summary>
    internal const int MaxEntries = 20;

    private readonly object _gate = new();
    private readonly string _directory;
    private readonly Func<DateTime> _utcNow;

    public InfoJsonCache(string directory)
        : this(directory, () => DateTime.UtcNow)
    {
    }

    internal InfoJsonCache(string directory, Func<DateTime> utcNow)
    {
        _directory = directory;
        _utcNow = utcNow;
    }

    /// <summary>Stores <paramref name="json"/> for the URL, replacing an older entry, then applies the limits.</summary>
    /// <returns>False when the file could not be written. The cache is optional, so that is not an error.</returns>
    public bool Put(string url, string json)
    {
        lock (_gate)
        {
            try
            {
                Directory.CreateDirectory(_directory);
                AtomicFile.WriteAllText(PathFor(url), json, _utcNow());
            }
            catch (Exception e) when (IsFileError(e))
            {
                return false;
            }

            Sweep();
            return true;
        }
    }

    /// <summary>The entry for exactly this URL, or null when there is none or it is too old.</summary>
    public string? FindFresh(string url)
    {
        lock (_gate)
        {
            var file = new FileInfo(PathFor(url));
            if (!file.Exists) return null;
            if (IsFresh(file)) return file.FullName;
            Delete(file.FullName);
            return null;
        }
    }

    public void Remove(string url)
    {
        lock (_gate) Delete(PathFor(url));
    }

    public void Clear()
    {
        lock (_gate)
        {
            foreach (var file in Files()) Delete(file.FullName);
        }
    }

    /// <summary>Deletes expired entries, leftovers of interrupted writes, and the oldest entries above the limit.</summary>
    public void Sweep()
    {
        lock (_gate)
        {
            var files = Files().ToLookup(file => file.Name.EndsWith(Suffix, StringComparison.Ordinal) && IsFresh(file));
            var surplus = files[true].OrderByDescending(file => file.LastWriteTimeUtc).Skip(MaxEntries);
            foreach (var file in files[false].Concat(surplus)) Delete(file.FullName);
        }
    }

    /// <summary>
    /// SHA-256 of the exact URL. No normalisation here: the preview and the queue use the same link, and treating
    /// two different URLs as equal could download the wrong video.
    /// </summary>
    internal static string KeyFor(string url)
    {
        using var sha256 = SHA256.Create();
        return BitConverter.ToString(sha256.ComputeHash(Encoding.UTF8.GetBytes(url))).Replace("-", "").ToLowerInvariant();
    }

    /// <summary>A negative age means the clock was moved back: the real age is unknown, so the entry is not used.</summary>
    private bool IsFresh(FileInfo file)
    {
        var age = _utcNow() - file.LastWriteTimeUtc;
        return age >= TimeSpan.Zero && age <= MaxAge;
    }

    private string PathFor(string url) => Path.Combine(_directory, KeyFor(url) + Suffix);

    private FileInfo[] Files()
    {
        try
        {
            var directory = new DirectoryInfo(_directory);
            return directory.Exists ? directory.GetFiles() : Array.Empty<FileInfo>();
        }
        catch (Exception e) when (IsFileError(e))
        {
            return Array.Empty<FileInfo>();
        }
    }

    private static void Delete(string path)
    {
        try
        {
            File.Delete(path);
        }
        catch (Exception e) when (IsFileError(e))
        {
            // In use, or already gone with its directory. The next sweep tries again.
        }
    }

    private static bool IsFileError(Exception e) => e is IOException or UnauthorizedAccessException;
}
