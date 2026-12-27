using System;

namespace FastDownloadLink.Core.Model;

/// <summary>One entry of the download queue or history. The queue owns the instances; others get a <see cref="Clone"/>.</summary>
public sealed class DownloadItem
{
    public long Id { get; set; }

    public string SourceUrl { get; set; } = "";

    /// <summary>URL that is downloaded: the normalized link, or the direct file URL of a file host.</summary>
    public string EngineUrl { get; set; } = "";

    public Platform Platform { get; set; } = Platform.Other;

    public string? ExtractorKey { get; set; }

    public string? MediaId { get; set; }

    public string Title { get; set; } = "";

    public string? Uploader { get; set; }

    public string? ThumbnailUrl { get; set; }

    public long? DurationSeconds { get; set; }

    public FormatChoice Choice { get; set; } = FormatChoice.Original;

    /// <summary>Fixed when the item is added; later changes of the setting do not affect it.</summary>
    public VideoContainer VideoContainer { get; set; } = VideoContainer.Mp4;

    /// <summary>"ZIP", "RAR"…; null for video and audio.</summary>
    public string? ArchiveType { get; set; }

    /// <summary>The source is one plain file, so nothing has to be merged.</summary>
    public bool DirectFile { get; set; }

    /// <summary>Name of the source file when it is known. An Original download is saved under it.</summary>
    public string? FileName { get; set; }

    /// <summary>Size of the source file when it is known.</summary>
    public long? SourceSizeBytes { get; set; }

    public DownloadStatus Status { get; set; } = DownloadStatus.Queued;

    public ErrorCode? ErrorCode { get; set; }

    public long? DownloadedBytes { get; set; }

    public long? TotalBytes { get; set; }

    /// <summary>Folder chosen when the item was added; also holds its working directory.</summary>
    public string DownloadFolder { get; set; } = "";

    /// <summary>Name of the working directory, unique also after the app was installed again.</summary>
    public string WorkName { get; set; } = "";

    /// <summary>Full path of the saved file, set when completed.</summary>
    public string? FilePath { get; set; }

    public long? FileSizeBytes { get; set; }

    public bool FileMissing { get; set; }

    public DateTimeOffset CreatedAt { get; set; }

    public DateTimeOffset? StartedAt { get; set; }

    public DateTimeOffset? CompletedAt { get; set; }

    /// <summary>When the item failed, was cancelled or interrupted.</summary>
    public DateTimeOffset? StoppedAt { get; set; }

    public DownloadItem Clone() => (DownloadItem)MemberwiseClone();
}

/// <summary>Live, in-memory progress of a running download.</summary>
public sealed class DownloadProgress
{
    public DownloadProgress(double? fraction, long? bytesPerSecond, long? etaSeconds, long? downloadedBytes, long? totalBytes)
    {
        Fraction = fraction;
        BytesPerSecond = bytesPerSecond;
        EtaSeconds = etaSeconds;
        DownloadedBytes = downloadedBytes;
        TotalBytes = totalBytes;
    }

    /// <summary>0..1, null when unknown (for example while merging).</summary>
    public double? Fraction { get; }

    public long? BytesPerSecond { get; }

    public long? EtaSeconds { get; }

    public long? DownloadedBytes { get; }

    public long? TotalBytes { get; }
}
