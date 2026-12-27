namespace FastDownloadLink.Core.Model;

/// <summary>User-facing error codes. Stored by name.</summary>
public enum ErrorCode
{
    InvalidUrl,
    UnsupportedUrl,
    PlaylistNotSupported,
    LoginRequired,
    PrivateOrRemoved,
    GeoBlocked,
    DrmProtected,
    LiveNotSupported,
    ExtractorError,
    Network,
    Timeout,
    NoSpace,
    StoragePermissionDenied,
    PostprocessError,
    Unknown,

    /// <summary>
    /// The source refuses downloads from this network or as a whole for now. On a Pixeldrain item it holds back
    /// every other queued Pixeldrain item.
    /// </summary>
    RateLimited,

    /// <summary>
    /// The source refuses this one file (captcha required, direct download blocked, flagged file). Never holds
    /// back other items.
    /// </summary>
    FileLocked,

    /// <summary>A file-host item that is neither video, audio nor an archive.</summary>
    UnsupportedFile,

    /// <summary>A file list without any supported file. Never stored on a queue item.</summary>
    NoMediaInList,
}

public static class ErrorCodeExtensions
{
    public static bool IsRetryable(this ErrorCode code) => code switch
    {
        ErrorCode.ExtractorError => true,
        ErrorCode.Network => true,
        ErrorCode.Timeout => true,
        // The downloaded part is kept, so a retry after freeing space continues from it.
        ErrorCode.NoSpace => true,
        // The folder can come back, for example with a removable drive.
        ErrorCode.StoragePermissionDenied => true,
        ErrorCode.PostprocessError => true,
        ErrorCode.Unknown => true,
        ErrorCode.RateLimited => true,
        ErrorCode.FileLocked => true,
        _ => false,
    };

    public static bool SuggestsEngineUpdate(this ErrorCode code) =>
        code == ErrorCode.ExtractorError || code == ErrorCode.Unknown;
}
