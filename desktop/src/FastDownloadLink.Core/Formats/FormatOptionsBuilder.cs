using System;
using System.Collections.Generic;
using System.Linq;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Formats;

/// <summary>
/// Builds the rows of the format list.
/// <list type="bullet">
/// <item>Video: real heights in 1..1080, distinct, descending. Formats without a known height are not listed, because
/// a row needs a "720p" style label.</item>
/// <item>Estimate per height: the best video at that height (H.264 preferred) plus the best audio (M4A preferred),
/// unless the video stream already has audio. Any missing size gives null.</item>
/// <item>Audio: M4A then MP3. The M4A estimate is the best M4A stream, the MP3 estimate is duration × 192 kbps.</item>
/// <item>Preselection: the highest video without a previous choice; the previous height or the nearest lower one,
/// else the lowest; the previous audio container. Without video rows M4A.</item>
/// <item>Original replaces the video rows when the source has video but no known height, and the audio rows for a
/// direct audio file. It never sits next to a height row. It is preselected unless the last choice was an audio
/// container that is offered.</item>
/// <item>An archive has one Original row and nothing else.</item>
/// </list>
/// </summary>
public static class FormatOptionsBuilder
{
    /// <summary>192 kbps / 8 bits.</summary>
    private const long Mp3BytesPerSecond = FormatChoice.Mp3BitrateKbps * 1000L / 8;

    private static readonly IReadOnlyList<FormatOption> NoOptions = Array.Empty<FormatOption>();

    public static FormatOptions Build(MediaInfo info, FormatChoice? lastChoice)
    {
        if (info.Kind == ContentKind.Archive)
        {
            var file = new FormatOption(FormatChoice.Original, info.FileSizeBytes);
            return new FormatOptions(NoOptions, NoOptions, file, FormatChoice.Original);
        }

        var formats = info.Formats;
        var video = VideoRows(info);
        var audio = AudioRows(info);
        var hasOriginal = video.Concat(audio).Any(option => option.Choice == FormatChoice.Original);
        var preselected = hasOriginal
            ? PreselectWithOriginal(audio, lastChoice)
            : Preselect(video.Select(option => ((FormatChoice.Video)option.Choice).Height).ToList(), lastChoice);
        return new FormatOptions(video, audio, null, preselected);
    }

    private static List<FormatOption> VideoRows(MediaInfo info)
    {
        var formats = info.Formats;
        var unknownHeight = formats.Where(f => f.HasVideo && f.Height == null).ToList();
        if (unknownHeight.Count > 0 && !formats.Any(f => f.HasVideo && f.Height != null))
        {
            var size = info.FileSizeBytes ?? (unknownHeight.Count == 1 ? unknownHeight[0].FileSizeBytes : null);
            return new List<FormatOption> { new(FormatChoice.Original, size) };
        }

        var bestAudio = BestAudio(formats);
        return formats
            .Where(f => f.HasVideo && f.Height >= 1 && f.Height <= FormatChoice.MaxVideoHeight)
            .GroupBy(f => f.Height!.Value)
            .OrderByDescending(group => group.Key)
            .Select(group => new FormatOption(new FormatChoice.Video(group.Key), EstimateVideo(group, bestAudio)))
            .ToList();
    }

    private static List<FormatOption> AudioRows(MediaInfo info)
    {
        var formats = info.Formats;
        var withAudio = formats.Where(f => f.HasAudio).ToList();
        if (info.DirectFile && withAudio.Count > 0 && !formats.Any(f => f.HasVideo))
        {
            var size = info.FileSizeBytes ?? (withAudio.Count == 1 ? withAudio[0].FileSizeBytes : null);
            return new List<FormatOption> { new(FormatChoice.Original, size) };
        }

        return new List<FormatOption>
        {
            new(new FormatChoice.Audio(AudioContainer.M4a), BestM4a(formats)?.FileSizeBytes),
            new(new FormatChoice.Audio(AudioContainer.Mp3), info.DurationSeconds * Mp3BytesPerSecond),
        };
    }

    private static FormatChoice PreselectWithOriginal(IEnumerable<FormatOption> audio, FormatChoice? lastChoice) =>
        lastChoice is FormatChoice.Audio && audio.Any(option => option.Choice == lastChoice)
            ? lastChoice
            : FormatChoice.Original;

    private static FormatChoice Preselect(IReadOnlyList<int> heights, FormatChoice? lastChoice)
    {
        if (lastChoice is FormatChoice.Audio) return lastChoice;
        if (heights.Count == 0) return new FormatChoice.Audio(AudioContainer.M4a);
        if (lastChoice is not FormatChoice.Video last) return new FormatChoice.Video(heights[0]);
        foreach (var height in heights)
        {
            if (height <= last.Height) return new FormatChoice.Video(height);
        }

        return new FormatChoice.Video(heights[heights.Count - 1]);
    }

    private static long? EstimateVideo(IEnumerable<MediaFormat> atHeight, MediaFormat? bestAudio)
    {
        // OrderBy is stable, so the first of equal formats wins.
        var best = atHeight
            .OrderByDescending(IsH264)
            .ThenByDescending(f => f.HasAudio)
            // Same order as yt-dlp: a stream of known size wins over an HLS variant without one.
            .ThenByDescending(f => f.FileSizeBytes != null)
            .ThenByDescending(f => f.BitrateKbps ?? 0.0)
            .ThenByDescending(f => f.FileSizeBytes ?? 0L)
            .First();
        return best.HasAudio ? best.FileSizeBytes : best.FileSizeBytes + bestAudio?.FileSizeBytes;
    }

    private static IEnumerable<MediaFormat> AudioOnly(IEnumerable<MediaFormat> formats) =>
        formats.Where(f => f.HasAudio && !f.HasVideo);

    private static MediaFormat? BestAudio(IEnumerable<MediaFormat> formats) =>
        AudioOnly(formats).OrderByDescending(IsM4a).ThenByDescending(f => f.BitrateKbps ?? 0.0).FirstOrDefault();

    private static MediaFormat? BestM4a(IEnumerable<MediaFormat> formats) =>
        AudioOnly(formats).Where(IsM4a).OrderByDescending(f => f.BitrateKbps ?? 0.0).FirstOrDefault();

    private static bool IsH264(MediaFormat format) =>
        StartsWith(format.VideoCodec, "avc") || StartsWith(format.VideoCodec, "h264");

    private static bool IsM4a(MediaFormat format) =>
        format.Ext.Equals("m4a", StringComparison.OrdinalIgnoreCase) || StartsWith(format.AudioCodec, "mp4a");

    private static bool StartsWith(string? codec, string prefix) =>
        codec != null && codec.StartsWith(prefix, StringComparison.OrdinalIgnoreCase);
}
