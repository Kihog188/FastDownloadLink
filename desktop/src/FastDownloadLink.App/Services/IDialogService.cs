using System;
using FastDownloadLink.App.Mvvm;

namespace FastDownloadLink.App.Services;

public enum AlreadyDownloadedChoice
{
    None,
    DownloadAgain,
    Open,
}

public enum DeleteChoice
{
    None,
    HistoryOnly,
    WithFile,
}

/// <summary>The question asked when the window is closed during downloads. It stays current while it is shown.</summary>
public sealed class CloseRequest : ObservableObject
{
    private int _runningCount;

    public CloseRequest(int runningCount) => _runningCount = runningCount;

    /// <summary>Nothing runs any more: close the dialog. Its answer no longer matters.</summary>
    public event EventHandler? Finished;

    public int RunningCount
    {
        get => _runningCount;
        internal set => Set(ref _runningCount, value);
    }

    internal void Finish() => Finished?.Invoke(this, EventArgs.Empty);
}

/// <summary>Modal questions. Called on the UI thread; every method returns after the dialog was closed.</summary>
public interface IDialogService
{
    /// <returns>True for "stop and exit", false for "keep downloading" and for a dismissed dialog.</returns>
    bool ConfirmClose(CloseRequest request);

    /// <param name="isArchive">The question then says "file" instead of "video".</param>
    AlreadyDownloadedChoice AskAlreadyDownloaded(bool isArchive);

    DeleteChoice AskDelete();

    /// <param name="start">Existing folder to start in, or null.</param>
    /// <returns>Full path, or null when dismissed.</returns>
    string? ChooseFolder(string? start);
}
