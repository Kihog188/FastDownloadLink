using System;
using System.Threading.Tasks;
using FastDownloadLink.App.Services;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.App.ViewModels;

public enum EngineUpdateState
{
    Idle,
    Checking,
    Updating,
}

/// <summary>The update of yt-dlp that the user can start in several places; only one runs at a time. UI thread only.</summary>
public sealed class EngineUpdates
{
    private readonly Func<string?> _version;
    private readonly Func<Action, Task<YtDlpUpdateResult>> _update;
    private readonly Action<Action> _onUiThread;
    private readonly INoticeBoard _notices;
    private readonly Action<AppException> _log;

    /// <param name="version">Installed version, null when there is none.</param>
    /// <param name="update">Checks and updates; calls its argument when there is a newer version.</param>
    public EngineUpdates(
        Func<string?> version,
        Func<Action, Task<YtDlpUpdateResult>> update,
        Action<Action> onUiThread,
        INoticeBoard notices,
        Action<AppException> log)
    {
        _version = version;
        _update = update;
        _onUiThread = onUiThread;
        _notices = notices;
        _log = log;
    }

    public event Action? StateChanged;

    /// <summary>A check has ended well: failed items are worth another attempt.</summary>
    public event Action? Succeeded;

    public EngineUpdateState State { get; private set; }

    public string? Version => _version();

    public bool CanUpdate => State == EngineUpdateState.Idle && Version != null;

    /// <returns>True when yt-dlp is the newest version now.</returns>
    public async Task<bool> RunAsync()
    {
        if (!CanUpdate) return false;
        SetState(EngineUpdateState.Checking);
        string text;
        var succeeded = false;
        try
        {
            var result = await _update(() => _onUiThread(() =>
            {
                if (State == EngineUpdateState.Checking) SetState(EngineUpdateState.Updating);
            }));
            succeeded = result != YtDlpUpdateResult.Skipped;
            text = result switch
            {
                YtDlpUpdateResult.Updated => AppResources.Text("NoticeEngineUpdated", Version ?? ""),
                YtDlpUpdateResult.UpToDate => AppResources.Text("NoticeEngineLatest"),
                _ => AppResources.Text("NoticeEngineBusy"),
            };
        }
        catch (AppException e)
        {
            _log(e);
            text = AppResources.Text("NoticeEngineFailed");
        }
        catch (Exception e)
        {
            // The state must not stay at "updating".
            _log(new AppException(ErrorCode.Unknown, e.GetType().Name + ": " + e.Message, e));
            text = AppResources.Text("NoticeEngineFailed");
        }

        // Before the state, so that a listener never shows the old button for a moment.
        if (succeeded) Succeeded?.Invoke();
        SetState(EngineUpdateState.Idle);
        _notices.Show(new Notice(text));
        return succeeded;
    }

    private void SetState(EngineUpdateState state)
    {
        State = state;
        StateChanged?.Invoke();
    }
}
