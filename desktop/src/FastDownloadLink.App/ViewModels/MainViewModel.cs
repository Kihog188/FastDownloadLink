using System;
using System.Linq;
using System.Threading.Tasks;
using System.Windows.Input;
using FastDownloadLink.App.Mvvm;
using FastDownloadLink.App.Services;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.App.ViewModels;

public enum AppPage
{
    Home,
    Downloads,
    Settings,
}

/// <summary>Holds the current notice. The view hides it after a time with <see cref="Dismiss"/>.</summary>
public sealed class NoticeBoard : INoticeBoard
{
    public event Action? Changed;

    public Notice? Current { get; private set; }

    public void Show(Notice notice)
    {
        Current = notice.ActionCommand is not { } command
            ? notice
            : new Notice(notice.Text, notice.ActionText, new Command(() =>
            {
                Dismiss();
                command.Execute(null);
            }));
        Changed?.Invoke();
    }

    public void Dismiss()
    {
        if (Current == null) return;
        Current = null;
        Changed?.Invoke();
    }
}

/// <summary>The window. UI thread only.</summary>
public sealed class MainViewModel : ObservableObject
{
    /// <summary>The app has to be gone within three seconds.</summary>
    private static readonly TimeSpan StopTimeout = TimeSpan.FromSeconds(2.5);

    private readonly DownloadQueue _queue;
    private readonly IToolSetup _tools;
    private readonly NoticeBoard _notices;
    private readonly IDialogService _dialogs;
    private readonly Command _toolRetry;
    private AppPage _currentPage;
    private double? _taskbarProgress;
    private CloseRequest? _closeRequest;
    private bool _allEnded;

    public MainViewModel(
        HomeViewModel home,
        DownloadsViewModel downloads,
        SettingsViewModel settings,
        DownloadQueue queue,
        IToolSetup tools,
        NoticeBoard notices,
        IDialogService dialogs,
        Action<Action> onUiThread)
    {
        Home = home;
        Downloads = downloads;
        Settings = settings;
        _queue = queue;
        _tools = tools;
        _notices = notices;
        _dialogs = dialogs;
        _toolRetry = new Command(tools.Retry);
        DismissNoticeCommand = new Command(notices.Dismiss);

        notices.Changed += () => Raise(nameof(Notice));
        tools.Changed += () => onUiThread(RaiseToolStatus);
        queue.Changed += _ => onUiThread(OnQueueChanged);
        queue.ProgressChanged += _ => onUiThread(UpdateTaskbar);
        queue.AllEnded += () => onUiThread(OnAllEnded);
        AppResources.LanguageChanged += (_, _) => RaiseToolStatus();
    }

    /// <summary>The window is going to close for certain, but work is still being stopped and saved.</summary>
    public event Action? Closing;

    /// <summary>The last running download has completed or failed: flash the taskbar button once.</summary>
    public event EventHandler? DownloadsEnded;

    public HomeViewModel Home { get; }

    public DownloadsViewModel Downloads { get; }

    public SettingsViewModel Settings { get; }

    /// <summary>Setting the current page again returns to its start.</summary>
    public AppPage CurrentPage
    {
        get => _currentPage;
        set
        {
            Settings.CloseSubPage();
            if (!Set(ref _currentPage, value)) return;
            if (value == AppPage.Downloads) Downloads.OnEntered();
            RaiseToolStatus();
        }
    }

    /// <summary>0 to 1 over all running items, null when nothing runs.</summary>
    public double? TaskbarProgress
    {
        get => _taskbarProgress;
        private set => Set(ref _taskbarProgress, value);
    }

    public Notice? Notice => _notices.Current;

    public ICommand DismissNoticeCommand { get; }

    /// <summary>Set only on the home page and only while the programs are not ready. A notice goes before it.</summary>
    public string? ToolStatusText
    {
        get
        {
            if (CurrentPage != AppPage.Home) return null;
            return _tools.State switch
            {
                ToolSetupState.Installing => AppResources.Text("ToolsDownloading", _tools.Percent),
                ToolSetupState.NoSpace => AppResources.Text("ErrorNoSpace"),
                ToolSetupState.Failed => AppResources.Text("ToolsFailed"),
                _ => null,
            };
        }
    }

    /// <summary>Null when there is nothing to retry.</summary>
    public ICommand? ToolRetryCommand =>
        CurrentPage == AppPage.Home && _tools.State is ToolSetupState.Failed or ToolSetupState.NoSpace ? _toolRetry : null;

    /// <summary>
    /// Call when the window is asked to close, and keep it open meanwhile. Asks when downloads are running, stops them
    /// and saves everything.
    /// </summary>
    /// <returns>True when the window may close now.</returns>
    public async Task<bool> TryCloseAsync()
    {
        if (_closeRequest != null) return false; // The question is already shown.
        if (_queue.RunningCount > 0)
        {
            _allEnded = false;
            _closeRequest = new CloseRequest(_queue.RunningCount);
            var stop = _dialogs.ConfirmClose(_closeRequest);
            _closeRequest = null;
            if (!stop && !_allEnded) return false;
        }

        Closing?.Invoke();
        await _queue.StopAsync(StopTimeout);
        return true;
    }

    /// <summary>The window came to the front: files may have been deleted in the meantime.</summary>
    public void OnActivated()
    {
        if (CurrentPage == AppPage.Downloads) Downloads.Refresh();
    }

    private void OnQueueChanged()
    {
        UpdateTaskbar();
        if (_closeRequest == null) return;
        var count = _queue.RunningCount;
        if (count > 0)
        {
            _closeRequest.RunningCount = count;
        }
        else if (_queue.IsIdle && !_allEnded)
        {
            _allEnded = true;
            _closeRequest.Finish();
        }
    }

    private void OnAllEnded()
    {
        OnQueueChanged();
        DownloadsEnded?.Invoke(this, EventArgs.Empty);
    }

    private void UpdateTaskbar()
    {
        var running = _queue.Snapshot().Where(item => item.Status is Core.Model.DownloadStatus.Downloading or Core.Model.DownloadStatus.Processing).ToList();
        TaskbarProgress = running.Count == 0
            ? null
            : running.Average(item => item.Status == Core.Model.DownloadStatus.Processing ? 1 : _queue.ProgressOf(item.Id)?.Fraction ?? 0);
    }

    private void RaiseToolStatus()
    {
        Raise(nameof(ToolStatusText));
        Raise(nameof(ToolRetryCommand));
    }
}
