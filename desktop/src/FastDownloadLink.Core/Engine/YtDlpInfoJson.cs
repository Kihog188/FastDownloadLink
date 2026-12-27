using System;
using System.Collections.Generic;
using System.Linq;
using FastDownloadLink.Core.Model;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// Subset of the <c>yt-dlp -J</c> output. Every field is optional, because extractors differ a lot. Numbers that
/// yt-dlp may print as floats (duration, sizes, bitrates) are doubles.
/// </summary>
internal sealed class YtDlpInfoJson
{
    [JsonProperty("_type")] public string? Type { get; set; }

    [JsonProperty("id")] public string? Id { get; set; }

    [JsonProperty("extractor_key")] public string? ExtractorKey { get; set; }

    [JsonProperty("webpage_url")] public string? WebpageUrl { get; set; }

    [JsonProperty("title")] public string? Title { get; set; }

    [JsonProperty("uploader")] public string? Uploader { get; set; }

    [JsonProperty("channel")] public string? Channel { get; set; }

    [JsonProperty("thumbnail")] public string? Thumbnail { get; set; }

    [JsonProperty("thumbnails")] public List<YtDlpThumbnailJson>? Thumbnails { get; set; }

    [JsonProperty("duration")] public double? Duration { get; set; }

    [JsonProperty("live_status")] public string? LiveStatus { get; set; }

    [JsonProperty("is_live")] public bool? IsLive { get; set; }

    /// <summary>True for a plain file URL handled by the Generic extractor.</summary>
    [JsonProperty("direct")] public bool? Direct { get; set; }

    [JsonProperty("formats")] public List<YtDlpFormatJson>? Formats { get; set; }

    // Single-format extractors may put the format fields at the top level instead of `formats`.
    [JsonProperty("format_id")] public string? FormatId { get; set; }

    [JsonProperty("ext")] public string? Ext { get; set; }

    [JsonProperty("vcodec")] public string? Vcodec { get; set; }

    [JsonProperty("acodec")] public string? Acodec { get; set; }

    [JsonProperty("width")] public int? Width { get; set; }

    [JsonProperty("height")] public int? Height { get; set; }

    [JsonProperty("tbr")] public double? Tbr { get; set; }

    [JsonProperty("filesize")] public double? Filesize { get; set; }

    [JsonProperty("filesize_approx")] public double? FilesizeApprox { get; set; }

    [JsonProperty("video_ext")] public string? VideoExt { get; set; }

    [JsonProperty("audio_ext")] public string? AudioExt { get; set; }
}

internal sealed class YtDlpFormatJson
{
    [JsonProperty("format_id")] public string? FormatId { get; set; }

    [JsonProperty("ext")] public string? Ext { get; set; }

    [JsonProperty("vcodec")] public string? Vcodec { get; set; }

    [JsonProperty("acodec")] public string? Acodec { get; set; }

    [JsonProperty("width")] public int? Width { get; set; }

    [JsonProperty("height")] public int? Height { get; set; }

    [JsonProperty("tbr")] public double? Tbr { get; set; }

    [JsonProperty("abr")] public double? Abr { get; set; }

    [JsonProperty("filesize")] public double? Filesize { get; set; }

    [JsonProperty("filesize_approx")] public double? FilesizeApprox { get; set; }

    [JsonProperty("format_note")] public string? FormatNote { get; set; }

    [JsonProperty("video_ext")] public string? VideoExt { get; set; }

    [JsonProperty("audio_ext")] public string? AudioExt { get; set; }
}

/// <summary>Converts the output of <c>yt-dlp -J</c> to a <see cref="MediaInfo"/>.</summary>
public static class YtDlpInfoParser
{
    /// <summary>Width of the preview on a screen with 200 % scaling.</summary>
    private const int PreviewWidth = 320;

    private const string None = "none";
    private const string UnknownCodec = "unknown";

    /// <exception cref="AppException">
    /// Unknown when the output is not usable JSON, PlaylistNotSupported for playlists and multi-item posts,
    /// LiveNotSupported for live or upcoming streams.
    /// </exception>
    public static MediaInfo Parse(string output, string requestedUrl) => ToMediaInfo(Read(output), requestedUrl);

    /// <summary>
    /// yt-dlp prints one JSON document, but stray lines may come before it. Starts at the first line that opens an
    /// object: taking the last such line would pick a nested object of a pretty-printed document.
    /// </summary>
    internal static string JsonDocument(string output)
    {
        var lineStart = 0;
        while (lineStart < output.Length)
        {
            var i = lineStart;
            while (i < output.Length && output[i] != '\n' && output[i] != '\r' && char.IsWhiteSpace(output[i])) i++;
            if (i < output.Length && output[i] == '{') return output.Substring(lineStart);
            var lineEnd = output.IndexOfAny(new[] { '\n', '\r' }, i);
            if (lineEnd < 0) break;
            lineStart = lineEnd + 1;
        }

        return output;
    }

    /// <summary>Platform from yt-dlp's extractor key ("Youtube", "TikTok", "VMTiktok", "Twitter", "FacebookReel"…).</summary>
    internal static Platform PlatformForExtractor(string? extractorKey)
    {
        var key = extractorKey?.ToLowerInvariant() ?? "";
        if (key.StartsWith("youtube", StringComparison.Ordinal)) return Platform.YouTube;
        if (key.IndexOf("tiktok", StringComparison.Ordinal) >= 0) return Platform.TikTok;
        if (key.StartsWith("twitter", StringComparison.Ordinal)) return Platform.X;
        if (key.StartsWith("instagram", StringComparison.Ordinal)) return Platform.Instagram;
        if (key.StartsWith("facebook", StringComparison.Ordinal)) return Platform.Facebook;
        return Platform.Other;
    }

    private static YtDlpInfoJson Read(string output)
    {
        try
        {
            return JsonConvert.DeserializeObject<YtDlpInfoJson>(JsonDocument(output), JsonFormat.Settings)
                ?? throw new JsonSerializationException("empty document");
        }
        catch (JsonException e)
        {
            throw new AppException(ErrorCode.Unknown, "Unable to parse yt-dlp JSON: " + e.Message, e);
        }
    }

    private static MediaInfo ToMediaInfo(YtDlpInfoJson json, string requestedUrl)
    {
        if (json.Type == "playlist" || json.Type == "multi_video")
        {
            throw new AppException(ErrorCode.PlaylistNotSupported, "_type=" + json.Type);
        }

        if (json.IsLive == true || json.LiveStatus == "is_live" || json.LiveStatus == "is_upcoming")
        {
            throw new AppException(ErrorCode.LiveNotSupported, "live_status=" + json.LiveStatus);
        }

        var id = json.Id ?? throw new AppException(ErrorCode.Unknown, "yt-dlp JSON has no id");
        var source = json.Formats is { Count: > 0 } ? json.Formats : new List<YtDlpFormatJson> { TopLevelFormat(json) };
        var formats = source.Select(ToMediaFormat).OfType<MediaFormat>().ToList();
        var directFile = json.Direct == true;
        return new MediaInfo(
            id: id,
            extractorKey: json.ExtractorKey ?? "Generic",
            webpageUrl: json.WebpageUrl ?? requestedUrl,
            platform: PlatformForExtractor(json.ExtractorKey),
            title: NullIfBlank(json.Title) ?? id,
            uploader: NullIfBlank(json.Uploader ?? json.Channel),
            thumbnailUrl: ThumbnailUrl(json),
            durationSeconds: json.Duration > 0 ? ToLong(Math.Floor(json.Duration.Value + 0.5)) : null,
            formats: formats,
            directFile: directFile,
            fileSizeBytes: directFile && formats.Count == 1 ? formats[0].FileSizeBytes : null);
    }

    private static YtDlpFormatJson TopLevelFormat(YtDlpInfoJson json) => new()
    {
        FormatId = json.FormatId ?? "default",
        Ext = json.Ext,
        Vcodec = json.Vcodec,
        Acodec = json.Acodec,
        Width = json.Width,
        Height = json.Height,
        Tbr = json.Tbr,
        Filesize = json.Filesize,
        FilesizeApprox = json.FilesizeApprox,
        VideoExt = json.VideoExt,
        AudioExt = json.AudioExt,
    };

    private static MediaFormat? ToMediaFormat(YtDlpFormatJson format)
    {
        if (format.FormatId == null) return null;
        var storyboard = format.FormatNote?.IndexOf("storyboard", StringComparison.OrdinalIgnoreCase) >= 0;
        if (storyboard || string.Equals(format.Ext, "mhtml", StringComparison.OrdinalIgnoreCase)) return null;

        var (video, audio) = Streams(format);
        if (video == null && audio == null) return null;
        var sides = new[] { format.Width, format.Height }.Where(side => side > 0).ToList();
        var size = format.Filesize ?? format.FilesizeApprox;
        return new MediaFormat(
            formatId: format.FormatId,
            ext: format.Ext ?? "",
            height: video == null ? null : sides.Min(),
            videoCodec: video,
            audioCodec: audio,
            fileSizeBytes: size > 0 ? ToLong(size.Value) : null,
            bitrateKbps: format.Tbr ?? format.Abr);
    }

    /// <summary>
    /// Codecs of one format; null means no such stream. The first matching rule wins:
    /// <list type="number">
    /// <item><c>vcodec</c> is "none": audio only, "unknown" when the audio codec is missing.</item>
    /// <item><c>vcodec</c> set: video with that codec; a missing <c>acodec</c> means no sound.</item>
    /// <item>Dimensions or <c>video_ext</c> known: video "unknown"; a missing <c>acodec</c> is "unknown" too.
    /// <c>audio_ext: "none"</c> is ignored, because yt-dlp reports it for plain MP4 files it did not probe.</item>
    /// <item>No codec info and a common video extension: both "unknown".</item>
    /// <item>An audio codec, an <c>audio_ext</c>, or no codec info and a common audio extension: audio only.</item>
    /// <item>Anything else has no stream.</item>
    /// </list>
    /// </summary>
    private static (string? Video, string? Audio) Streams(YtDlpFormatJson format)
    {
        var acodec = format.Acodec;
        var ext = format.Ext ?? "";
        var noCodec = format.Vcodec == null && acodec == null;
        var audioOrUnknown = acodec == None ? null : acodec ?? UnknownCodec;

        if (format.Vcodec == None) return (null, audioOrUnknown);
        if (format.Vcodec != null) return (format.Vcodec, acodec == None ? null : acodec);
        if (format.Width != null || format.Height != null) return (UnknownCodec, audioOrUnknown);
        if (format.VideoExt != null && format.VideoExt != None) return (UnknownCodec, audioOrUnknown);
        if (noCodec && MediaExtensions.IsVideo(ext)) return (UnknownCodec, UnknownCodec);
        if (acodec == None) return (null, null);
        if (acodec != null || (format.AudioExt != null && format.AudioExt != None)) return (null, audioOrUnknown);
        return MediaExtensions.IsAudio(ext) ? (null, UnknownCodec) : (null, null);
    }

    private static string? NullIfBlank(string? value) => string.IsNullOrWhiteSpace(value) ? null : value;

    /// <summary>Truncates; out-of-range values are capped, because an unchecked cast would give garbage.</summary>
    private static long ToLong(double value) => value >= long.MaxValue ? long.MaxValue : (long)value;

    /// <summary>
    /// A JPEG when there is one, because Windows shows WebP only with an extra codec: the smallest that is large enough,
    /// else the best one.
    /// </summary>
    private static string? ThumbnailUrl(YtDlpInfoJson json)
    {
        var preferred = NullIfBlank(json.Thumbnail);
        if (preferred != null && IsJpeg(preferred)) return preferred;
        var jpegs = (json.Thumbnails ?? new()).Where(thumbnail => thumbnail?.Url != null && IsJpeg(thumbnail.Url)).ToList();
        var best = jpegs.Where(thumbnail => thumbnail.Width >= PreviewWidth).OrderBy(thumbnail => thumbnail.Width).FirstOrDefault()
            ?? jpegs.LastOrDefault();
        return best?.Url ?? preferred;
    }

    private static bool IsJpeg(string url)
    {
        var path = url.Split('?', '#')[0];
        return path.EndsWith(".jpg", StringComparison.OrdinalIgnoreCase) || path.EndsWith(".jpeg", StringComparison.OrdinalIgnoreCase);
    }
}

internal sealed class YtDlpThumbnailJson
{
    [JsonProperty("url")] public string? Url { get; set; }

    [JsonProperty("width")] public double? Width { get; set; }
}
