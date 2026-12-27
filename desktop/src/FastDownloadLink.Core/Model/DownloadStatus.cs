namespace FastDownloadLink.Core.Model;

/// <summary>Stored by name.</summary>
public enum DownloadStatus
{
    Queued,
    Downloading,
    Processing,
    Completed,
    Failed,
    Canceled,
    Interrupted,
}

public static class DownloadStatusExtensions
{
    public static bool IsRunning(this DownloadStatus status) =>
        status == DownloadStatus.Downloading || status == DownloadStatus.Processing;

    public static bool IsPending(this DownloadStatus status) => status == DownloadStatus.Queued || status.IsRunning();

    public static bool CanRetry(this DownloadStatus status) =>
        status == DownloadStatus.Failed || status == DownloadStatus.Canceled || status == DownloadStatus.Interrupted;
}
