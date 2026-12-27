namespace FastDownloadLink.Core.Model;

public sealed class MediaFormat
{
    public MediaFormat(
        string formatId,
        string ext,
        int? height,
        string? videoCodec,
        string? audioCodec,
        long? fileSizeBytes,
        double? bitrateKbps)
    {
        FormatId = formatId;
        Ext = ext;
        Height = height;
        VideoCodec = videoCodec;
        AudioCodec = audioCodec;
        FileSizeBytes = fileSizeBytes;
        BitrateKbps = bitrateKbps;
    }

    public string FormatId { get; }

    public string Ext { get; }

    /// <summary>Short side of the picture, so a vertical 1080x1920 clip is 1080.</summary>
    public int? Height { get; }

    /// <summary>Null when the format has no video stream.</summary>
    public string? VideoCodec { get; }

    /// <summary>Null when the format has no audio stream.</summary>
    public string? AudioCodec { get; }

    /// <summary>Exact or approximate size reported by the source.</summary>
    public long? FileSizeBytes { get; }

    public double? BitrateKbps { get; }

    public bool HasVideo => VideoCodec != null;

    public bool HasAudio => AudioCodec != null;
}
