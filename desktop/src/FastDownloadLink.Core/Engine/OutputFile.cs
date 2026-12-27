using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Engine;

/// <summary>Finds and names the result of a yt-dlp run in the working directory of an item.</summary>
internal static class OutputFile
{
    private static readonly string[] UnfinishedExtensions = { "part", "ytdl", "temp", "tmp" };

    /// <summary>
    /// The newest finished file, or null. Single streams of a merge (<c>media.f137.mp4</c>), files ffmpeg is still
    /// writing (<c>media.temp.mp4</c>) and partial downloads all have a second dot in their name.
    /// </summary>
    public static string? FindFinished(string directory) =>
        new DirectoryInfo(directory).GetFiles()
            .Where(file => file.Length > 0 && IsFinishedName(file.Name))
            .OrderByDescending(file => file.LastWriteTimeUtc)
            .FirstOrDefault()?.FullName;

    /// <summary>
    /// Renames the file when its extension is not a known one but its first bytes tell the container.
    /// </summary>
    public static string WithKnownExtension(string path)
    {
        var extension = ExtensionOf(path);
        if (MediaExtensions.IsVideo(extension) || MediaExtensions.IsAudio(extension) || MediaExtensions.IsNonMedia(extension)) return path;
        string? sniffed;
        using (var stream = File.OpenRead(path)) sniffed = ContainerSniffer.Sniff(stream);
        if (sniffed == null) return path;
        var target = Path.ChangeExtension(path, sniffed);
        if (File.Exists(target)) return path;
        File.Move(path, target);
        return target;
    }

    /// <summary>A page or an error document that was saved instead of the file.</summary>
    public static bool IsNonMedia(string path)
    {
        var extension = ExtensionOf(path);
        return extension.Length == 0 || MediaExtensions.IsNonMedia(extension);
    }

    /// <summary>Like <see cref="IsNonMedia"/>, but decided by the content, whatever the name says.</summary>
    public static bool IsPage(string path)
    {
        try
        {
            using var stream = File.OpenRead(path);
            return ContainerSniffer.Sniff(stream) == "html";
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return false; // Held for a moment, for example by an antivirus. The download itself has succeeded.
        }
    }

    /// <summary>The extension ffmpeg writes to without a temporary file, or null when the choice never does that.</summary>
    public static string? ConvertedExtension(FormatChoice choice, VideoContainer container) => choice switch
    {
        FormatChoice.Video when container == VideoContainer.Mkv => "mkv",
        FormatChoice.Audio { Container: AudioContainer.M4a } => "m4a",
        FormatChoice.Audio => "mp3",
        _ => null,
    };

    /// <summary>
    /// Deletes the result of a conversion that was interrupted. yt-dlp converts <c>media.mp4</c> straight into
    /// <c>media.mkv</c> and deletes the source only afterwards, so both files together mean that the second one is
    /// incomplete. The next run would otherwise take it for a finished download.
    /// </summary>
    public static async Task DeleteLeftoverConversionAsync(
        string directory, FormatChoice choice, VideoContainer container, CancellationToken cancellationToken)
    {
        var extension = ConvertedExtension(choice, container);
        if (extension == null) return;
        var leftover = LeftoverConversion(Directory.GetFiles(directory).Select(path => Path.GetFileName(path)!), extension);
        if (leftover == null) return;
        for (var attempt = 1; ; attempt++)
        {
            try
            {
                File.Delete(Path.Combine(directory, leftover));
                return;
            }
            catch (Exception e) when (attempt < 60 && e is IOException or UnauthorizedAccessException)
            {
                // Windows can hold a large file for a moment after the program that wrote it was stopped.
                await Task.Delay(50, cancellationToken).ConfigureAwait(false);
            }
        }
    }

    internal static string? LeftoverConversion(IEnumerable<string> fileNames, string convertedExtension)
    {
        var finished = fileNames.Where(IsFinishedName).ToList();
        var converted = finished.Find(name => HasExtension(name, convertedExtension));
        return converted != null && finished.Exists(name => !HasExtension(name, convertedExtension)) ? converted : null;
    }

    private static bool IsFinishedName(string name)
    {
        if (!string.Equals(Path.GetFileNameWithoutExtension(name), YtDlpArgs.OutputBaseName, StringComparison.OrdinalIgnoreCase)) return false;
        return !UnfinishedExtensions.Contains(ExtensionOf(name), StringComparer.OrdinalIgnoreCase);
    }

    private static bool HasExtension(string name, string extension) =>
        string.Equals(ExtensionOf(name), extension, StringComparison.OrdinalIgnoreCase);

    private static string ExtensionOf(string path) => Path.GetExtension(path).TrimStart('.');
}
