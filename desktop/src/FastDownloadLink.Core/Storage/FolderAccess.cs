using System;
using System.IO;

namespace FastDownloadLink.Core.Storage;

public static class FolderAccess
{
    /// <summary>
    /// Creates the folder when needed and tries to write a file in it. False as well when its path is too long for the
    /// partial files. Can take seconds for a lost network share.
    /// </summary>
    public static bool IsWritable(string folder)
    {
        if (!WorkDirectory.HasRoom(folder)) return false;
        try
        {
            Directory.CreateDirectory(folder);
            var probe = Path.Combine(folder, ".fastdl-" + Guid.NewGuid().ToString("N"));
            using (new FileStream(probe, FileMode.CreateNew, FileAccess.Write, FileShare.None, 1, FileOptions.DeleteOnClose))
            {
                return true;
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException or NotSupportedException)
        {
            return false;
        }
    }

    /// <summary>The folder or the closest one above it that exists, or null. Can take seconds as well.</summary>
    public static string? NearestExisting(string path)
    {
        try
        {
            var folder = path;
            while (!string.IsNullOrEmpty(folder) && !Directory.Exists(folder)) folder = Path.GetDirectoryName(folder);
            return string.IsNullOrEmpty(folder) ? null : folder;
        }
        catch (Exception e) when (e is ArgumentException or PathTooLongException)
        {
            return null;
        }
    }
}
