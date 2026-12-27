using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using Microsoft.Win32.SafeHandles;

namespace FastDownloadLink.Core.Storage;

/// <summary>
/// Moves a finished file to the download folder under its final name. The working directory is on the same volume, so
/// this is a rename: the file appears complete and takes no extra space. An existing file is never replaced.
/// </summary>
public sealed class FileSaver
{
    private const string InternetZone = "[ZoneTransfer]\r\nZoneId=3\r\n";
    private const string PartExtension = "part";

    /// <summary>Players look at the content; without any extension the file would not open at all.</summary>
    private const string UnknownExtension = "mp4";
    private const uint GenericWrite = 0x40000000;
    private const uint CreateAlways = 2;

    /// <summary>Choosing a free name and taking it must not be interleaved.</summary>
    private readonly object _gate = new();

    /// <returns>Full path of the saved file.</returns>
    /// <exception cref="IOException"/>
    /// <exception cref="UnauthorizedAccessException"/>
    public string Save(DownloadItem item, string finishedFile)
    {
        MarkAsDownloaded(finishedFile);
        lock (_gate)
        {
            Directory.CreateDirectory(item.DownloadFolder);
            for (var attempt = 1; ; attempt++)
            {
                var target = Target(item, finishedFile);
                Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                try
                {
                    File.Move(finishedFile, target);
                    return target;
                }
                catch (IOException) when (attempt < 10 && Exists(target))
                {
                    // Another program took the name in the meantime.
                }
                catch (IOException) when (attempt < 10 && File.Exists(finishedFile))
                {
                    // An antivirus can hold a new file for a moment.
                    System.Threading.Thread.Sleep(100);
                }
            }
        }
    }

    private static string Target(DownloadItem item, string finishedFile)
    {
        var folder = item.DownloadFolder;
        bool Taken(string name) => Exists(Path.Combine(folder, name));

        if (item.ArchiveType != null)
        {
            var name = FileNames.ArchiveFileName(folder, item.FileName ?? item.Title);
            // A file that has the name of the sub-folder makes that sub-folder unusable.
            var subfolder = FileNames.ArchiveSubfolder(
                sub => sub == null ? Taken(name) : File.Exists(Path.Combine(folder, sub)) || Taken(Path.Combine(sub, name)));
            return subfolder == null ? Path.Combine(folder, name) : Path.Combine(folder, subfolder, name);
        }

        if (item.Choice == FormatChoice.Original && item.FileName != null)
        {
            return Path.Combine(folder, FileNames.OriginalFileName(folder, item.FileName, MediaExtension(finishedFile), Taken));
        }

        var extension = FileNames.SavedExtension(Path.GetExtension(finishedFile).TrimStart('.'));
        if (extension == PartExtension) extension = MediaExtension(finishedFile);
        return Path.Combine(folder, FileNames.MediaFileName(folder, item.Title, item.Choice, extension, Taken));
    }

    /// <summary>For a file whose name does not tell what it is.</summary>
    private static string MediaExtension(string finishedFile)
    {
        var extension = Path.GetExtension(finishedFile).TrimStart('.').ToLowerInvariant();
        if (MediaExtensions.IsMedia(extension)) return extension;
        try
        {
            using var stream = File.OpenRead(finishedFile);
            if (ContainerSniffer.Sniff(stream) is { } sniffed && MediaExtensions.IsMedia(sniffed)) return sniffed;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Held for a moment, for example by an antivirus.
        }

        return UnknownExtension;
    }

    private static bool Exists(string path) => File.Exists(path) || Directory.Exists(path);

    /// <summary>
    /// Adds the mark browsers add, so Windows still warns before a program, also one from an archive, is started. The
    /// stream moves with the file. File systems without streams refuse it, which is fine.
    /// </summary>
    internal static void MarkAsDownloaded(string path)
    {
        // .NET Framework does not accept the name of a stream as a path.
        using var handle = CreateFile(path + ":Zone.Identifier", GenericWrite, 0, IntPtr.Zero, CreateAlways, 0, IntPtr.Zero);
        if (handle.IsInvalid) return;
        try
        {
            using var stream = new FileStream(handle, FileAccess.Write);
            var bytes = Encoding.ASCII.GetBytes(InternetZone);
            stream.Write(bytes, 0, bytes.Length);
        }
        catch (Exception e) when (e is IOException or Win32Exception or UnauthorizedAccessException)
        {
            // Only the warning is lost.
        }
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, EntryPoint = "CreateFileW")]
    private static extern SafeFileHandle CreateFile(
        string name, uint access, uint share, IntPtr security, uint disposition, uint flags, IntPtr template);
}
