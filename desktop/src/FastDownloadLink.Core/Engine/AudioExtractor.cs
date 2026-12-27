using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Core.Engine;

/// <summary>Takes the first sound track out of a file on disk with ffmpeg.</summary>
internal static class AudioExtractor
{
    /// <param name="ffmpegDirectory">Folder with ffmpeg.exe and ffprobe.exe.</param>
    /// <returns>Full path of the finished file, next to the source.</returns>
    /// <exception cref="AppException">PostprocessError, also when the source has no sound.</exception>
    public static async Task<string> ExtractAsync(
        string ffmpegDirectory, string source, AudioContainer container, CancellationToken cancellationToken)
    {
        var directory = Path.GetDirectoryName(source)!;
        var extension = container == AudioContainer.M4a ? "m4a" : "mp3";
        var codec = container == AudioContainer.M4a
            ? await CodecAsync(ffmpegDirectory, source, directory, cancellationToken).ConfigureAwait(false)
            : null;

        // Written under another name first, so an interrupted file is never taken for a finished one.
        var temporary = Path.Combine(directory, YtDlpArgs.OutputBaseName + ".temp." + extension);
        var finished = Path.Combine(directory, YtDlpArgs.OutputBaseName + "." + extension);
        var result = await ToolProcess
            .RunAsync(
                Path.Combine(ffmpegDirectory, "ffmpeg.exe"),
                Arguments(source, temporary, container, codec),
                directory,
                cancellationToken: cancellationToken)
            .ConfigureAwait(false);
        if (result.ExitCode != 0) throw Failure(result);
        try
        {
            File.Delete(finished);
            File.Move(temporary, finished);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            throw FileErrors.ToAppException(e);
        }

        return finished;
    }

    /// <summary>M4A keeps the sound as it is when the container can hold it.</summary>
    internal static IReadOnlyList<string> Arguments(string source, string target, AudioContainer container, string? codec)
    {
        var args = new List<string> { "-nostdin", "-hide_banner", "-v", "error", "-y", "-i", source, "-map", "0:a:0", "-vn", "-sn", "-dn" };
        if (container == AudioContainer.Mp3)
        {
            args.AddRange(new[] { "-c:a", "libmp3lame", "-b:a", FormatChoice.Mp3BitrateKbps.ToString(CultureInfo.InvariantCulture) + "k" });
        }
        else
        {
            args.AddRange(codec is "aac" or "alac" ? new[] { "-c:a", "copy" } : new[] { "-c:a", "aac", "-b:a", "192k" });
            args.AddRange(new[] { "-movflags", "+faststart" });
        }

        args.Add(target);
        return args;
    }

    private static async Task<string> CodecAsync(
        string ffmpegDirectory, string source, string directory, CancellationToken cancellationToken)
    {
        var arguments = new[]
        {
            "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=codec_name", "-of", "default=noprint_wrappers=1:nokey=1", source,
        };
        var result = await ToolProcess
            .RunAsync(Path.Combine(ffmpegDirectory, "ffprobe.exe"), arguments, directory, cancellationToken: cancellationToken)
            .ConfigureAwait(false);
        if (result.ExitCode != 0) throw Failure(result);
        return result.Output.Trim();
    }

    private static AppException Failure(ToolResult result)
    {
        var mapped = YtDlpErrorMapper.Map(result.ErrorOutput);
        return new AppException(
            mapped == ErrorCode.NoSpace ? mapped : ErrorCode.PostprocessError,
            "ffmpeg exit code " + result.ExitCode + ": " + YtDlpErrorMapper.Shorten(result.ErrorOutput));
    }
}
