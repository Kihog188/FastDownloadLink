using System.Collections.Generic;

namespace FastDownloadLink.Core.Model;

/// <summary>Metadata of a single item, from yt-dlp or a file host API.</summary>
public sealed class MediaInfo
{
    public MediaInfo(
        string id,
        string extractorKey,
        string webpageUrl,
        Platform platform,
        string title,
        string? uploader,
        string? thumbnailUrl,
        long? durationSeconds,
        IReadOnlyList<MediaFormat> formats,
        bool directFile = false,
        long? fileSizeBytes = null,
        string? canonicalUrl = null,
        string? engineUrl = null,
        string? archiveType = null,
        bool available = true,
        string? fileName = null)
    {
        Id = id;
        ExtractorKey = extractorKey;
        WebpageUrl = webpageUrl;
        Platform = platform;
        Title = title;
        Uploader = uploader;
        ThumbnailUrl = thumbnailUrl;
        DurationSeconds = durationSeconds;
        Formats = formats;
        DirectFile = directFile;
        FileSizeBytes = fileSizeBytes;
        CanonicalUrl = canonicalUrl;
        EngineUrl = engineUrl;
        ArchiveType = archiveType;
        Available = available;
        FileName = fileName;
    }

    public string Id { get; }

    public string ExtractorKey { get; }

    public string WebpageUrl { get; }

    public Platform Platform { get; }

    /// <summary>For an archive this is the full original file name, extension included.</summary>
    public string Title { get; }

    public string? Uploader { get; }

    public string? ThumbnailUrl { get; }

    public long? DurationSeconds { get; }

    /// <summary>Empty for an archive.</summary>
    public IReadOnlyList<MediaFormat> Formats { get; }

    /// <summary>Plain file URL (yt-dlp reports <c>direct: true</c>) or a file-host item.</summary>
    public bool DirectFile { get; }

    /// <summary>Size of the whole file when the source reports it.</summary>
    public long? FileSizeBytes { get; }

    /// <summary>Stored as the source URL instead of the pasted link.</summary>
    public string? CanonicalUrl { get; }

    /// <summary>Downloaded instead of the normalized link.</summary>
    public string? EngineUrl { get; }

    /// <summary>"ZIP", "RAR"…; null for video and audio.</summary>
    public string? ArchiveType { get; }

    /// <summary>False for an archive that is listed but cannot be downloaded.</summary>
    public bool Available { get; }

    /// <summary>Complete name of the source file when the source reports one.</summary>
    public string? FileName { get; }

    public ContentKind Kind => ArchiveType == null ? ContentKind.Media : ContentKind.Archive;
}
