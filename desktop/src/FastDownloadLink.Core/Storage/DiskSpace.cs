using System;
using System.IO;
using System.Runtime.InteropServices;

namespace FastDownloadLink.Core.Storage;

public static class DiskSpace
{
    /// <summary>Below this the disk counts as full: programs fail in many ways then, not only with a clear message.</summary>
    internal const long FullBytes = 8L * 1024 * 1024;

    /// <summary>
    /// Bytes this user may still write to the volume of <paramref name="folder"/>, which does not have to exist yet.
    /// Null when the volume is not available.
    /// </summary>
    public static long? FreeBytes(string folder)
    {
        try
        {
            string? existing = Path.GetFullPath(folder);
            while (existing != null && !Directory.Exists(existing)) existing = Path.GetDirectoryName(existing);
            if (existing == null) return null;
            // Also works for network shares and mounted folders, unlike DriveInfo.
            var path = existing.EndsWith("\\", StringComparison.Ordinal) ? existing : existing + "\\";
            return GetDiskFreeSpaceEx(path, out var free, IntPtr.Zero, IntPtr.Zero) ? (long)Math.Min(free, long.MaxValue) : null;
        }
        catch (Exception e) when (e is ArgumentException or IOException or NotSupportedException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetDiskFreeSpaceEx(string directory, out ulong freeForUser, IntPtr total, IntPtr totalFree);
}
