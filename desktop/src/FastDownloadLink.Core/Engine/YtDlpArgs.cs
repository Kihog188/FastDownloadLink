using System;
using System.Collections.Generic;
using System.Globalization;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Engine;

/// <summary>Locations of the helper programs yt-dlp may start.</summary>
public sealed class YtDlpToolPaths
{
    public YtDlpToolPaths(string ffmpegDirectory, string quickJsPath)
    {
        FfmpegDirectory = ffmpegDirectory;
        QuickJsPath = quickJsPath;
    }

    /// <summary>Folder with ffmpeg.exe and ffprobe.exe.</summary>
    public string FfmpegDirectory { get; }

    public string QuickJsPath { get; }
}

/// <summary>
/// Builds yt-dlp argument lists, one entry per argument and without any quoting. A download runs in the working
/// directory of its item, so no path and no title is ever part of the output template.
/// </summary>
public static class YtDlpArgs
{
    /// <summary>File name without extension of every finished download.</summary>
    public const string OutputBaseName = "media";

    private const string OutputTemplate = OutputBaseName + ".%(ext)s";

    /// <summary>Prints the metadata of <paramref name="url"/> as JSON.</summary>
    /// <param name="extra">More options, see <see cref="ExtractionAttempts"/>.</param>
    public static IReadOnlyList<string> Info(YtDlpToolPaths tools, string url, IReadOnlyList<string>? extra = null)
    {
        var args = EnvironmentOptions(tools);
        args.AddRange(InfoOptions());
        if (extra != null) args.AddRange(extra);
        AddUrl(args, url);
        return args;
    }

    /// <summary>Downloads <paramref name="url"/> into the working directory.</summary>
    /// <param name="directFile">The URL is known to be one plain file, see <see cref="FormatOptions"/>.</param>
    /// <param name="infoJsonPath">
    /// Saved <c>-J</c> output. yt-dlp then skips the extraction and takes the media from that file; the URL is left
    /// out, otherwise it would be extracted and downloaded as well.
    /// </param>
    /// <param name="extra">More options, see <see cref="ExtractionAttempts"/>.</param>
    public static IReadOnlyList<string> Download(
        YtDlpToolPaths tools,
        string url,
        FormatChoice choice,
        bool directFile = false,
        VideoContainer container = VideoContainer.Mp4,
        string? infoJsonPath = null,
        IReadOnlyList<string>? extra = null)
    {
        var args = EnvironmentOptions(tools);
        args.AddRange(DownloadOptions());
        args.Add("-o");
        args.Add(OutputTemplate);
        args.AddRange(FormatOptions(choice, directFile, container));
        if (extra != null) args.AddRange(extra);
        if (infoJsonPath == null)
        {
            AddUrl(args, url);
        }
        else
        {
            args.Add("--load-info-json");
            args.Add(infoJsonPath);
        }

        return args;
    }

    internal static IReadOnlyList<string> InfoOptions() => new[]
    {
        "-J",
        "--no-playlist",
        "--flat-playlist",
        "--no-warnings",
        "--socket-timeout", "15",
    };

    /// <summary>Never add <c>--print</c>: it implies <c>--quiet</c> and removes the progress lines.</summary>
    internal static IReadOnlyList<string> DownloadOptions() => new[]
    {
        "--no-playlist",
        "--no-mtime",
        "--newline",
        "--no-warnings",
        "--socket-timeout", "30",
        "--retries", "3",
        "--fragment-retries", "3",
        "--concurrent-fragments", "3",
        // Reuse .part files when retrying an interrupted or failed item.
        "--continue",
    };

    /// <summary>
    /// Video: sorted with <c>-S res:H</c> instead of a height filter, because the height of a vertical video is its
    /// long side (1920 for a 1080x1920 clip). <c>res</c> is the smallest dimension, and <c>res:H</c> means "largest
    /// not above H, otherwise the smallest above". MKV selects the same streams and only changes the container:
    /// <c>--merge-output-format</c> covers merged streams, <c>--remux-video</c> a source that is already one file.
    /// <para>
    /// Original: one format as delivered; '/' is a fallback order, never a merge. A plain file also gets
    /// <c>--fixup never</c> so its bytes stay untouched. Other sources may be HLS or DASH: <c>b/ba</c> never picks a
    /// stream without sound, and the default fixup repairs the container.
    /// </para>
    /// <para>M4A ends with <c>/b</c> so a direct video file without an audio-only format can still be extracted.</para>
    /// </summary>
    internal static IReadOnlyList<string> FormatOptions(FormatChoice choice, bool directFile, VideoContainer container)
    {
        switch (choice)
        {
            case FormatChoice.Video video:
                var height = Math.Min(video.Height, FormatChoice.MaxVideoHeight).ToString(CultureInfo.InvariantCulture);
                var options = new List<string>
                {
                    "-f", "bv*+ba/b",
                    "-S", "res:" + height + ",vcodec:h264,acodec:aac,ext:mp4:m4a",
                };
                options.AddRange(container == VideoContainer.Mkv
                    ? new[] { "--merge-output-format", "mkv", "--remux-video", "mkv" }
                    : new[] { "--merge-output-format", "mp4" });
                return options;
            case FormatChoice.Audio { Container: AudioContainer.M4a }:
                return new[] { "-f", "ba[ext=m4a]/ba[acodec^=mp4a]/ba/b", "-x", "--audio-format", "m4a" };
            case FormatChoice.Audio:
                var quality = FormatChoice.Mp3BitrateKbps.ToString(CultureInfo.InvariantCulture) + "K";
                return new[] { "-f", "ba/b", "-x", "--audio-format", "mp3", "--audio-quality", quality };
            default:
                return directFile ? new[] { "-f", "b/bv*/ba", "--fixup", "never" } : new[] { "-f", "b/ba" };
        }
    }

    /// <summary>Keeps yt-dlp settings and plugins installed on the machine from changing the result.</summary>
    private static List<string> EnvironmentOptions(YtDlpToolPaths tools) => new()
    {
        "--ignore-config",
        "--no-plugin-dirs",
        "--no-cache-dir",
        "--encoding", "utf-8",
        "--ffmpeg-location", tools.FfmpegDirectory,
        "--no-js-runtimes",
        "--js-runtimes", "quickjs:" + tools.QuickJsPath,
    };

    /// <summary>Everything after "--" is a URL, even when it starts with a dash.</summary>
    private static void AddUrl(List<string> args, string url)
    {
        args.Add("--");
        args.Add(url);
    }
}
