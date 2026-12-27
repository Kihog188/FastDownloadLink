using System;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Tools;

public enum ToolSetupState
{
    Installing,
    Ready,
    Failed,
    NoSpace,
}

/// <summary>Programs that some work depends on.</summary>
[Flags]
public enum ToolNeeds
{
    None = 0,

    /// <summary>yt-dlp and QuickJS.</summary>
    Engine = 1,
    Ffmpeg = 2,
}

/// <summary>
/// Inner exception of an <see cref="AppException"/>: the work could not be done because a program is missing or does
/// not start. It can be repeated once the programs are back.
/// </summary>
public sealed class ToolsUnavailableException : Exception
{
    public ToolsUnavailableException()
        : base("The tools are not available")
    {
    }

    public static AppException Create() => new(ErrorCode.Unknown, "The tools are not available", new ToolsUnavailableException());

    public static bool IsCauseOf(AppException error) => error.InnerException is ToolsUnavailableException;
}

/// <summary>How far the programs are, and what the user can do about it.</summary>
public interface IToolSetup
{
    /// <summary>Raised on a background thread when anything below changes.</summary>
    event Action? Changed;

    ToolSetupState State { get; }

    /// <summary>0 to 99 over all programs; never goes down during one installation.</summary>
    int Percent { get; }

    bool Has(ToolNeeds needs);

    void Retry();
}

/// <summary>
/// Installs the programs in the background and tells the rest of the app how far it is. Programs that disappear or stop
/// working are installed again once by themselves; after that the user has to ask for it.
/// </summary>
public sealed class ToolSetup : IToolSetup, IDisposable
{
    private readonly object _gate = new();
    private readonly CancellationTokenSource _disposed = new();
    private readonly Toolchain _toolchain;
    private readonly Action<AppException> _log;
    private TaskCompletionSource<bool> _changed = NewSignal();
    private ToolSetupState _state = ToolSetupState.Installing;
    private int _percent;
    private bool _installing;
    private bool _repeat;
    private bool _repaired;
    private bool _repairRequested;

    /// <param name="log">Receives every failed installation.</param>
    public ToolSetup(Toolchain toolchain, Action<AppException> log)
    {
        _toolchain = toolchain;
        _log = log;
        if (toolchain.Current != null) _state = ToolSetupState.Ready;
        toolchain.Changed += RaiseChanged;
    }

    /// <summary>Raised on a background thread when the state, the percentage or the installed programs change.</summary>
    public event Action? Changed;

    public ToolSetupState State
    {
        get
        {
            lock (_gate) return _state;
        }
    }

    /// <summary>0 to 99 over all programs; never goes down during one installation.</summary>
    public int Percent
    {
        get
        {
            lock (_gate) return _percent;
        }
    }

    /// <summary>Installs what is missing. Does nothing more when everything is there.</summary>
    public void Start() => Begin();

    /// <summary>Asked for by the user after a failure.</summary>
    public void Retry()
    {
        lock (_gate) _repaired = false;
        Begin();
    }

    /// <summary>
    /// Whether the programs are there. When they have disappeared since they were installed, this also starts to install
    /// them again.
    /// </summary>
    public bool Has(ToolNeeds needs)
    {
        if (!IsMissing(needs)) return true;
        lock (_gate)
        {
            if (_state != ToolSetupState.Ready || _repairRequested) return false;
            _repairRequested = true;
        }

        // Not on this thread: the caller may hold a lock that a listener of Changed needs.
        Task.Run(() =>
        {
            lock (_gate) _repairRequested = false;
            if (IsMissing(needs)) Repair();
        });
        return false;
    }

    /// <summary>Waits for yt-dlp and QuickJS, not for ffmpeg.</summary>
    /// <returns>False when they could not be installed.</returns>
    public async Task<bool> WaitForEngineAsync(CancellationToken cancellationToken)
    {
        var cancelled = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        using var registration = cancellationToken.Register(() => cancelled.TrySetResult(true));
        while (true)
        {
            Task signal;
            lock (_gate) signal = _changed.Task;
            cancellationToken.ThrowIfCancellationRequested();
            if (Has(ToolNeeds.Engine)) return true;
            if (State is ToolSetupState.Failed or ToolSetupState.NoSpace) return false;
            await Task.WhenAny(signal, cancelled.Task).ConfigureAwait(false);
        }
    }

    /// <summary>
    /// Call after a failure that a damaged program could have caused. Installs the damaged ones again.
    /// </summary>
    /// <returns>True when a program was damaged, so the failed work is worth repeating later.</returns>
    public async Task<bool> RepairIfBrokenAsync(CancellationToken cancellationToken)
    {
        if (!await _toolchain.FindBrokenAsync(cancellationToken).ConfigureAwait(false)) return false;
        Repair();
        return true;
    }

    public void Dispose()
    {
        _toolchain.Changed -= RaiseChanged;
        _disposed.Cancel();
    }

    private bool IsMissing(ToolNeeds needs) =>
        ((needs & ToolNeeds.Engine) != 0 && _toolchain.Engine == null) || ((needs & ToolNeeds.Ffmpeg) != 0 && !_toolchain.HasFfmpeg);

    private void Repair()
    {
        bool giveUp;
        lock (_gate)
        {
            if (_installing)
            {
                _repeat = true;
                return;
            }

            giveUp = _repaired;
            _repaired = true;
            if (giveUp)
            {
                if (_state == ToolSetupState.Failed) return;
                _state = ToolSetupState.Failed;
            }
        }

        if (giveUp) RaiseChanged();
        else Begin();
    }

    private void Begin()
    {
        lock (_gate)
        {
            if (_installing || _disposed.IsCancellationRequested) return;
            _installing = true;
            _percent = 0;
            // Programs of an older version keep working while newer ones are installed: nothing to report then.
            _state = _toolchain.Current != null ? ToolSetupState.Ready : ToolSetupState.Installing;
        }

        RaiseChanged();
        _ = Task.Run(InstallAsync);
    }

    private async Task InstallAsync()
    {
        while (true)
        {
            var result = ToolSetupState.Ready;
            try
            {
                await _toolchain.EnsureReadyAsync(new Reporter(this), _disposed.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return;
            }
            catch (AppException e)
            {
                _log(e);
                result = e.Code == ErrorCode.NoSpace ? ToolSetupState.NoSpace : ToolSetupState.Failed;
            }
            catch (Exception e)
            {
                _log(new AppException(ErrorCode.Unknown, "tools: " + e.GetType().Name + ": " + e.Message, e));
                result = ToolSetupState.Failed;
            }

            lock (_gate)
            {
                var again = _repeat && !_repaired;
                _repeat = false;
                if (again)
                {
                    _repaired = true;
                }
                else
                {
                    _state = _toolchain.Current != null ? ToolSetupState.Ready : result == ToolSetupState.Ready ? ToolSetupState.Failed : result;
                    _installing = false;
                }

                if (again) continue;
            }

            RaiseChanged();
            return;
        }
    }

    private void Report(ToolProgress progress)
    {
        lock (_gate)
        {
            if (!(progress.TotalBytes > 0)) return;
            // The rest is for checking and unpacking.
            var percent = (int)Math.Min(99, progress.DownloadedBytes * 100 / progress.TotalBytes.Value);
            if (percent <= _percent) return;
            _percent = percent;
        }

        RaiseChanged();
    }

    private void RaiseChanged()
    {
        TaskCompletionSource<bool> signal;
        lock (_gate)
        {
            signal = _changed;
            _changed = NewSignal();
        }

        signal.TrySetResult(true);
        Changed?.Invoke();
    }

    private static TaskCompletionSource<bool> NewSignal() => new(TaskCreationOptions.RunContinuationsAsynchronously);

    /// <summary>Reports on the calling thread, so the order is kept.</summary>
    private sealed class Reporter : IProgress<ToolProgress>
    {
        private readonly ToolSetup _owner;

        public Reporter(ToolSetup owner) => _owner = owner;

        public void Report(ToolProgress value) => _owner.Report(value);
    }
}
