using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using FastDownloadLink.App.Mvvm;
using FastDownloadLink.App.Services;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.App.ViewModels;

public enum DownloadsTab
{
    Active,
    Done,
}

/// <summary>Unfinished and completed downloads. Every command takes the row as its parameter. UI thread only.</summary>
public sealed class DownloadsViewModel : ObservableObject
{
    private readonly Dictionary<long, DownloadRowViewModel> _rows = new();
    private readonly DownloadQueue _queue;
    private readonly DownloadLibrary _library;
    private readonly EngineUpdates _engine;
    private readonly IDialogService _dialogs;
    private readonly IShellService _shell;
    private readonly INoticeBoard _notices;
    private readonly Func<DateTime> _now;
    private DownloadsTab _selectedTab;
    private ObservableCollection<DownloadRowViewModel>? _active;
    private ObservableCollection<DownloadRowViewModel>? _done;

    /// <param name="now">Local time.</param>
    public DownloadsViewModel(
        DownloadQueue queue,
        DownloadLibrary library,
        EngineUpdates engine,
        IDialogService dialogs,
        IShellService shell,
        INoticeBoard notices,
        Action<Action> onUiThread,
        Func<DateTime>? now = null)
    {
        _queue = queue;
        _library = library;
        _engine = engine;
        _dialogs = dialogs;
        _shell = shell;
        _notices = notices;
        _now = now ?? (() => DateTime.Now);

        OpenCommand = ForRow(OpenAsync);
        ShowInFolderCommand = ForRow(ShowInFolderAsync);
        CopyLinkCommand = ForRow(CopyLinkAsync);
        UpdateCommand = Command.Async(_engine.RunAsync, () => _engine.CanUpdate);
        DownloadAgainCommand = ForRow(row => _queue.RetryAsync(row.Item.Id));
        RetryCommand = ForRow(row => _queue.RetryAsync(row.Item.Id));
        CancelCommand = ForRow(row => _queue.CancelAsync(row.Item.Id));
        RemoveCommand = ForRow(row => _queue.RemoveAsync(row.Item.Id));
        DeleteCommand = ForRow(DeleteAsync);

        queue.Changed += id => onUiThread(() => OnChanged(id));
        queue.ProgressChanged += id => onUiThread(() => OnProgress(id));
        engine.StateChanged += () => OnEngineChanged(succeeded: false);
        engine.Succeeded += () => OnEngineChanged(succeeded: true);
        AppResources.LanguageChanged += (_, _) => RefreshRows();
    }

    public DownloadsTab SelectedTab
    {
        get => _selectedTab;
        set => Set(ref _selectedTab, value);
    }

    /// <summary>Oldest first. Null until the saved items have been read.</summary>
    public ObservableCollection<DownloadRowViewModel>? Active
    {
        get => _active;
        private set => Set(ref _active, value);
    }

    /// <summary>Newest first, so rows of one <see cref="DownloadRowViewModel.DateGroup"/> are next to each other.</summary>
    public ObservableCollection<DownloadRowViewModel>? Done
    {
        get => _done;
        private set => Set(ref _done, value);
    }

    public Command OpenCommand { get; }

    public Command ShowInFolderCommand { get; }

    public Command CopyLinkCommand { get; }

    /// <summary>Updates yt-dlp.</summary>
    public Command UpdateCommand { get; }

    public Command DownloadAgainCommand { get; }

    public Command RetryCommand { get; }

    public Command CancelCommand { get; }

    /// <summary>Without a question.</summary>
    public Command RemoveCommand { get; }

    /// <summary>Asks first.</summary>
    public Command DeleteCommand { get; }

    /// <summary>The page is shown: always starts with the unfinished items.</summary>
    internal void OnEntered()
    {
        SelectedTab = DownloadsTab.Active;
        Refresh();
    }

    /// <summary>Looks for deleted files and brings the names of the days up to date.</summary>
    internal void Refresh()
    {
        RefreshRows();
        _ = _library.RefreshMissingAsync();
    }

    /// <summary>The saved items have been read.</summary>
    internal void OnLoaded()
    {
        _rows.Clear();
        foreach (var item in _queue.Snapshot()) _rows[item.Id] = new DownloadRowViewModel(item);
        Active = new(_rows.Values.Where(row => !row.IsDone).OrderBy(row => row.Item.Id));
        Done = new(_rows.Values.Where(row => row.IsDone).OrderByDescending(row => row.Item.CompletedAt).ThenByDescending(row => row.Item.Id));
        Refresh();
        if (_queue.IsLocked) Show("NoticeFileInUse");
    }

    private static Command ForRow(Func<DownloadRowViewModel, Task> execute) =>
        Command.Async(parameter => parameter is DownloadRowViewModel row ? execute(row) : Task.CompletedTask);

    private void OnChanged(long id)
    {
        if (Active == null || Done == null) return;
        var item = _queue.Find(id);
        _rows.TryGetValue(id, out var row);
        if (item == null)
        {
            if (row == null) return;
            _rows.Remove(id);
            (row.IsDone ? Done : Active).Remove(row);
            return;
        }

        var isDone = item.Status == DownloadStatus.Completed;
        if (row != null && row.IsDone == isDone)
        {
            row.Update(item, _queue.ProgressOf(id));
            return;
        }

        if (row != null) (row.IsDone ? Done : Active).Remove(row);
        row = new DownloadRowViewModel(item);
        row.Update(item, _queue.ProgressOf(id));
        row.Refresh(_now().Date);
        _rows[id] = row;
        if (isDone) Insert(Done, row, other => other.Item.CompletedAt > item.CompletedAt);
        else Insert(Active, row, other => other.Item.Id < id, fromEnd: true);
    }

    /// <param name="isBefore">Whether another row stays in front of the new one.</param>
    /// <param name="fromEnd">Start looking where the new row most likely belongs.</param>
    private static void Insert(
        ObservableCollection<DownloadRowViewModel> rows, DownloadRowViewModel row, Func<DownloadRowViewModel, bool> isBefore, bool fromEnd = false)
    {
        int index;
        if (fromEnd)
        {
            index = rows.Count;
            while (index > 0 && !isBefore(rows[index - 1])) index--;
        }
        else
        {
            index = 0;
            while (index < rows.Count && isBefore(rows[index])) index++;
        }

        rows.Insert(index, row);
    }

    private void OnProgress(long id)
    {
        if (_rows.TryGetValue(id, out var row) && row.Item.Status == DownloadStatus.Downloading) row.UpdateProgress(_queue.ProgressOf(id));
    }

    private void OnEngineChanged(bool succeeded)
    {
        UpdateCommand.RaiseCanExecuteChanged();
        foreach (var row in _rows.Values) row.SetEngineState(_engine.State != EngineUpdateState.Idle, succeeded);
    }

    private void RefreshRows()
    {
        var today = _now().Date;
        foreach (var row in _rows.Values) row.Refresh(today);
    }

    private async Task OpenAsync(DownloadRowViewModel row)
    {
        // A file that is gone changes the row, which then offers what is still possible.
        if (!await _library.CheckFileAsync(row.Item.Id) || row.Item.FilePath is not { } path) return;
        if (await _shell.OpenFileAsync(path) == OpenFileResult.Refused) Show("ErrorUnsupportedFile");
    }

    private async Task ShowInFolderAsync(DownloadRowViewModel row)
    {
        var path = row.Item.FilePath;
        var folder = path == null ? row.Item.DownloadFolder : Path.GetDirectoryName(path);
        if (string.IsNullOrEmpty(folder) || !await _shell.ShowInFolderAsync(folder!, path)) Show("FileMissing");
    }

    private Task CopyLinkAsync(DownloadRowViewModel row)
    {
        if (_shell.WriteClipboard(row.Item.SourceUrl)) Show("NoticeCopied");
        return Task.CompletedTask;
    }

    private async Task DeleteAsync(DownloadRowViewModel row)
    {
        var choice = _dialogs.AskDelete();
        if (choice == DeleteChoice.None) return;
        var result = await _library.DeleteAsync(row.Item.Id, choice == DeleteChoice.WithFile);
        if (result == DeleteResult.InUse) Show("NoticeFileInUse");
    }

    private void Show(string textKey) => _notices.Show(new Notice(AppResources.Text(textKey)));
}
