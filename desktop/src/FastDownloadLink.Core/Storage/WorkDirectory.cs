using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace FastDownloadLink.Core.Storage;

/// <summary>Private folder with the unfinished files of one item.</summary>
public static class WorkDirectory
{
    private const string RootName = ".fastdl";

    private const int CreateAttempts = 10;

    /// <summary>"\media.f137.mp4.part-Frag1234.part", the longest name yt-dlp usually needs.</summary>
    private const int LongestFileLength = 34;

    /// <summary>Longest path that every program can use.</summary>
    private const int MaxPathLength = 259;

    private static readonly Regex Name = new(@"\A[0-9a-f]{8}-[0-9a-f]{12}\z", RegexOptions.CultureInvariant);

    private static readonly TimeSpan RetryDelay = TimeSpan.FromMilliseconds(50);

    /// <summary>On the volume of the download folder, so that saving is only a rename.</summary>
    /// <exception cref="ArgumentException">
    /// The name is not one from <see cref="NewName"/>, and the folder could be anywhere; or the download folder has
    /// characters that Windows does not allow.
    /// </exception>
    public static string PathFor(string downloadFolder, string workName) => IsName(workName)
        ? Path.Combine(downloadFolder, RootName, workName)
        : throw new ArgumentException("Not the name of a working directory", nameof(workName));

    /// <summary>Whether the name has the form of <see cref="NewName"/>.</summary>
    public static bool IsName(string? workName) => workName != null && Name.IsMatch(workName);

    /// <summary>
    /// Whether the partial files fit below the longest path Windows allows. Programs cannot be started in a longer folder,
    /// even where Windows is set up to allow longer paths.
    /// </summary>
    public static bool HasRoom(string downloadFolder) =>
        downloadFolder.TrimEnd('\\', '/').Length + 1 + RootName.Length + 1 + 21 + LongestFileLength <= MaxPathLength;

    /// <summary>
    /// A new name that never meets the leftovers of another item. The prefix tells the folders of this data folder from
    /// those of another Windows user who downloads to the same place.
    /// </summary>
    public static string NewName(string dataRoot) => Prefix(dataRoot) + Guid.NewGuid().ToString("N").Substring(0, 12);

    /// <summary>Creates the folder below a hidden parent.</summary>
    /// <exception cref="IOException"/>
    /// <exception cref="UnauthorizedAccessException"/>
    public static void Create(string directory) => Create(directory, path => Directory.CreateDirectory(path));

    internal static void Create(string directory, Action<string> create)
    {
        for (var attempt = 1; ; attempt++)
        {
            try
            {
                create(directory);
                break;
            }
            catch (Exception e) when (attempt < CreateAttempts && e is IOException or UnauthorizedAccessException)
            {
                // An item that ends at the same moment deletes the empty parent.
                Thread.Sleep(20);
            }
        }

        // Afterwards, because the parent cannot be deleted any more now that it has content.
        var parent = Directory.GetParent(directory)!;
        if ((parent.Attributes & FileAttributes.Hidden) == 0) parent.Attributes |= FileAttributes.Hidden;
    }

    /// <summary>Deletes the working directories of this data folder that nobody needs any more.</summary>
    /// <returns>False when something is left, or when the download folder is not there and may still have something.</returns>
    public static async Task<bool> SweepAsync(string downloadFolder, string dataRoot, Func<string, bool> isUsed)
    {
        try
        {
            var clean = true;
            // Listed instead of asked for: "not there" and "not accessible" look the same otherwise.
            var roots = new DirectoryInfo(downloadFolder).GetDirectories(RootName);
            foreach (var directory in roots.SelectMany(root => root.GetDirectories(Prefix(dataRoot) + "*")))
            {
                if (!isUsed(directory.Name)) clean &= await DeleteAsync(directory.FullName, TimeSpan.Zero).ConfigureAwait(false);
            }

            DeleteEmptyRoot(downloadFolder);
            return clean;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return false; // Tried again with the next start.
        }
        catch (Exception e) when (e is ArgumentException or NotSupportedException)
        {
            return true; // Not a folder that can exist.
        }
    }

    /// <summary>Leaves nothing in the download folder once no item is unfinished.</summary>
    public static void DeleteEmptyRoot(string downloadFolder)
    {
        try
        {
            Directory.Delete(Path.Combine(downloadFolder, RootName), recursive: false);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Not empty, or not there.
        }
    }

    private static string Prefix(string dataRoot)
    {
        using var sha256 = SHA256.Create();
        var hash = sha256.ComputeHash(Encoding.UTF8.GetBytes(dataRoot.ToUpperInvariant()));
        return BitConverter.ToString(hash, 0, 4).Replace("-", "").ToLowerInvariant() + "-";
    }

    /// <summary>
    /// Deletes the folder with its content. Keeps trying for a short time, because an antivirus or an ended process
    /// can hold a file for a moment.
    /// </summary>
    /// <returns>False when something is still there.</returns>
    public static async Task<bool> DeleteAsync(string directory, TimeSpan? timeout = null)
    {
        var limit = timeout ?? TimeSpan.FromSeconds(2);
        var elapsed = Stopwatch.StartNew();
        while (true)
        {
            try
            {
                if (Directory.Exists(directory)) Directory.Delete(directory, recursive: true);
                // Deletion is only complete once the last handle is closed.
                if (!Directory.Exists(directory)) return true;
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Tried again below.
            }

            if (elapsed.Elapsed >= limit) return false;
            await Task.Delay(RetryDelay).ConfigureAwait(false);
        }
    }
}
