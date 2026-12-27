using System;
using System.Reflection;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.ViewModels;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.App;

/// <summary>
/// Creates and connects everything. Create it on the UI thread after the application resources are loaded, show the
/// window with <see cref="Main"/>, then call <see cref="StartAsync"/>.
/// </summary>
public sealed class AppServices : IDisposable
{
    private readonly SynchronizationContext _ui;
    private readonly InfoJsonCache _infoCache;
    private readonly Toolchain _toolchain;
    private readonly HttpFileFetcher _fetcher = new();
    private readonly PixeldrainClient _pixeldrainClient = new();
    private readonly PixeldrainDownloader _pixeldrainDownloader = new();
    private readonly YtDlpUpdater _updater;
    private readonly ToolSetup _tools;
    private readonly DownloadQueue _queue;
    private readonly ErrorLog _log;
    private readonly PowerGuard _power;
    private readonly SystemTheme _theme;
    private bool _checkedForUpdate;

    public AppServices(IDialogService dialogs)
        : this(dialogs, new AppPaths())
    {
    }

    internal AppServices(IDialogService dialogs, AppPaths paths)
    {
        _ui = SynchronizationContext.Current ?? throw new InvalidOperationException("Needs the UI thread");
        Settings = new SettingsStore(paths.Settings);
        AppResources.ApplyLanguage(Settings.Current.Language);
        _theme = new SystemTheme(OnUiThread, AppResources.ApplyTheme);

        _toolchain = new Toolchain(paths.Tools, _fetcher);
        _log = CreateLog(paths, () => _toolchain.YtDlpVersion);
        _tools = new ToolSetup(_toolchain, e => _log.Append(e.Code, e.Detail));
        _infoCache = new InfoJsonCache(paths.InfoCache);
        var runner = new YtDlpRunner(() => _toolchain.Engine);
        var downloader = new ItemDownloader(
            new YtDlpDownloader(runner, _infoCache), _pixeldrainDownloader, _infoCache, _toolchain, _tools);
        _queue = new DownloadQueue(
            new DownloadStore(paths.Downloads), downloader, new FileSaver(), _log, paths.Root, () => Settings.DownloadFolder);
        _updater = new YtDlpUpdater(_toolchain, () => _queue.RunningCount == 0);

        var library = new DownloadLibrary(_queue);
        var notices = new NoticeBoard();
        var shell = new ShellService();
        var engine = new EngineUpdates(
            () => _toolchain.Engine == null ? null : _toolchain.YtDlpVersion,
            onNewVersion => Task.Run(() => _updater.UpdateAsync(onNewVersion, CancellationToken.None)),
            OnUiThread,
            notices,
            e => _log.Append(e.Code, "update: " + e.Detail));
        var analyzer = new LinkAnalyzer(new MediaInfoService(runner, _infoCache), _pixeldrainClient, _tools, _log);

        var home = new HomeViewModel(
            analyzer,
            new EnqueueService(_queue, library, Settings),
            library,
            Settings,
            _tools,
            engine,
            dialogs,
            shell,
            notices,
            OnUiThread,
            () => Main!.CurrentPage = AppPage.Downloads);
        var downloads = new DownloadsViewModel(_queue, library, engine, dialogs, shell, notices, OnUiThread);
        var settings = new SettingsViewModel(
            Settings, _tools, engine, dialogs, shell, notices, OnUiThread, AppResources.ApplyLanguage, Version);
        Main = new MainViewModel(home, downloads, settings, _queue, _tools, notices, dialogs, OnUiThread);

        _power = new PowerGuard(_queue.NotifyResumed);
        _queue.Changed += _ => OnUiThread(() => _power.KeepAwake(_queue.RunningCount > 0));
        _tools.Changed += OnToolsChanged;
    }

    private static string Version => Assembly.GetExecutingAssembly().GetName().Version.ToString(3);

    public MainViewModel Main { get; }

    /// <summary>For the size and position of the window; everything else goes through the view models.</summary>
    public SettingsStore Settings { get; }

    internal static ErrorLog CreateLog(AppPaths paths, Func<string?> engineVersion) => new(paths.ErrorLog, Version, engineVersion);

    /// <summary>Reads the saved items, installs missing programs and continues waiting downloads.</summary>
    public async Task StartAsync()
    {
        if (!Settings.IsLoaded)
        {
            if (await Settings.LoadAsync()) AppResources.ApplyLanguage(Settings.Current.Language);
            Main.Settings.OnLoaded();
        }

        await _queue.LoadAsync();
        Main.Downloads.OnLoaded();
        await Task.Run(async () =>
        {
            _infoCache.Sweep();
            await _toolchain.CleanStagingAsync().ConfigureAwait(false);
        });
        _queue.Start();
        _tools.Start();
    }

    /// <summary>Windows is shutting down or the user logs off: stops everything without a question and waits for it.</summary>
    public void StopNow() => Task.Run(() => _queue.StopAsync(TimeSpan.FromSeconds(2))).Wait(TimeSpan.FromSeconds(3));

    public void Dispose()
    {
        _theme.Dispose();
        _power.Dispose();
        _tools.Dispose();
        _queue.Dispose();
        _pixeldrainDownloader.Dispose();
        _pixeldrainClient.Dispose();
        _fetcher.Dispose();
    }

    /// <summary>Always later, never inside the caller, which may hold a lock.</summary>
    private void OnUiThread(Action action) => _ui.Post(_ => action(), null);

    private void OnToolsChanged()
    {
        // Items may have been waiting for a program.
        _queue.Pump();
        if (_checkedForUpdate || _tools.State != ToolSetupState.Ready) return;
        _checkedForUpdate = true;
        _ = Task.Run(async () =>
        {
            try
            {
                await _updater.UpdateIfDueAsync(CancellationToken.None).ConfigureAwait(false);
            }
            catch (AppException e)
            {
                // Tried again with the next start.
                _log.Append(e.Code, "automatic update: " + e.Detail);
            }
        });
    }
}
