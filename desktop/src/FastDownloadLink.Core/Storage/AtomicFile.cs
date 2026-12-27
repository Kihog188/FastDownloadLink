using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

namespace FastDownloadLink.Core.Storage;

/// <summary>Replaces a small file in one step, so readers see the old or the new content and never a part of it.</summary>
internal static class AtomicFile
{
    public const string TempSuffix = ".tmp";

    private const int ReplaceExisting = 0x1;
    private const int WriteThrough = 0x8;

    /// <param name="lastWriteTimeUtc">Modification time of the new file; the current time when null.</param>
    /// <exception cref="IOException"/>
    /// <exception cref="UnauthorizedAccessException"/>
    public static void WriteAllText(string path, string text, DateTime? lastWriteTimeUtc = null)
    {
        var temp = path + TempSuffix;
        try
        {
            using (var stream = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                var bytes = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false).GetBytes(text);
                stream.Write(bytes, 0, bytes.Length);
                stream.Flush(flushToDisk: true);
            }

            if (lastWriteTimeUtc != null) File.SetLastWriteTimeUtc(temp, lastWriteTimeUtc.Value);
            if (!MoveFileEx(temp, path, ReplaceExisting | WriteThrough))
            {
                throw new IOException("Unable to replace " + Path.GetFileName(path), Marshal.GetHRForLastWin32Error());
            }
        }
        catch
        {
            File.Delete(temp);
            throw;
        }
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool MoveFileEx(string source, string target, int flags);
}
