namespace FastDownloadLink.App.Controls;

/// <summary>What a <see cref="DownloadRow"/> shows. The row chooses its own buttons, fixed texts and menu from it.</summary>
public enum DownloadRowState
{
    Waiting,
    Downloading,
    Processing,

    /// <summary>StatusText holds the error; the button is Retry.</summary>
    Failed,

    /// <summary>StatusText holds the error; the button is Update.</summary>
    FailedNeedsUpdate,

    /// <summary>As above while the update runs; the button is replaced by a text.</summary>
    FailedUpdating,

    /// <summary>A failure that can only be removed.</summary>
    FailedFinal,

    Interrupted,
    Cancelled,
    Completed,

    /// <summary>Completed, but the file is no longer on disk.</summary>
    FileMissing,
}
