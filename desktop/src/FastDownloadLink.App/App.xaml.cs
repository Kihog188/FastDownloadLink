using System;
using System.Windows;
using FastDownloadLink.App.Services;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.App;

public partial class App : Application
{
    private SingleInstance? _instance;
    private AppServices? _services;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        AppDomain.CurrentDomain.UnhandledException += OnUnhandledException;
        _instance = SingleInstance.TryStart();
        if (_instance == null)
        {
            Shutdown();
            return;
        }

        var window = Open(dialogs => new AppServices(dialogs));
        // Waits, so that the other start gets no answer when this app is already closing. Not for long: a busy window
        // comes to the front later.
        _instance.Activated += () => Dispatcher.BeginInvoke(new Action(window.BringToFront)).Wait(TimeSpan.FromSeconds(3));
        _services!.Main.Closing += _instance.StopAnswering;
    }

    /// <summary>The app still ends, but the reason can be found afterwards. Any thread.</summary>
    private static void OnUnhandledException(object sender, UnhandledExceptionEventArgs e)
    {
        if (e.ExceptionObject is Exception exception) AppServices.CreateLog(new AppPaths(), () => null).AppendCrash(exception);
    }

    protected override void OnSessionEnding(SessionEndingCancelEventArgs e)
    {
        base.OnSessionEnding(e);
        (MainWindow as MainWindow)?.AllowClose();
        _services?.StopNow();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _services?.Dispose();
        _instance?.Dispose();
        base.OnExit(e);
    }

    /// <summary>Creates everything, shows the window and starts the work.</summary>
    internal MainWindow Open(Func<IDialogService, AppServices> create)
    {
        var dialogs = new DialogService();
        _services = create(dialogs);
        var window = new MainWindow(_services.Main, _services.Settings);
        MainWindow = window;
        window.Show();
        dialogs.Owner = window;
        Start(_services);
        return window;
    }

    /// <summary>A failure here would otherwise stay unnoticed in the task.</summary>
    private static async void Start(AppServices services) => await services.StartAsync();
}
