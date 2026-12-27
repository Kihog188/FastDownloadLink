using System;
using System.ComponentModel;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Shell;
using System.Windows.Threading;
using FastDownloadLink.App.Controls;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.ViewModels;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.App;

public partial class MainWindow : Window
{
    private const double SmallestWidth = 480;
    private const double SmallestHeight = 440;

    private readonly MainViewModel _main;
    private readonly SettingsStore _settings;
    private readonly DispatcherTimer _noticeTimer = new();
    private Notice? _shownNotice;
    private bool _toolFailureShown;
    private WindowState _lastShownState = WindowState.Normal;
    private bool _closing;
    private bool _mayClose;
    private bool _closed;

    public MainWindow(MainViewModel main, SettingsStore settings)
    {
        InitializeComponent();
        _main = main;
        _settings = settings;
        DataContext = main;
        Home.DataContext = main.Home;
        Downloads.DataContext = main.Downloads;
        Settings.DataContext = main.Settings;
        TitleBar.Follow(this);
        Restore();

        Navigation.SelectedIndex = (int)main.CurrentPage;
        Navigation.SelectionChanged += OnNavigationChanged;
        // Choosing the page that is already shown goes back to its start.
        Navigation.PreviewMouseLeftButtonUp += OnNavigationClick;
        Navigation.PreviewKeyDown += OnNavigationKey;

        _noticeTimer.Tick += OnNoticeTimeout;
        NoticeBar.MouseEnter += (_, _) => _noticeTimer.Stop();
        NoticeBar.MouseLeave += (_, _) => StartNoticeTimer();
        NoticeBar.IsKeyboardFocusWithinChanged += (_, _) => StartNoticeTimer();
        NoticeButton.Click += (_, _) => _noticeTimer.Stop();

        main.PropertyChanged += OnMainChanged;
        main.DownloadsEnded += (_, _) => Flash();
        SourceInitialized += (_, _) => FitToScreen();
        ContentRendered += (_, _) => Home.FocusInput();
        Activated += (_, _) => main.OnActivated();
        Closed += (_, _) => _closed = true;
        StateChanged += (_, _) =>
        {
            if (WindowState != WindowState.Minimized) _lastShownState = WindowState;
        };

        ShowPage();
        ShowNotice();
    }

    /// <summary>Restores a minimized window and gives it the keyboard.</summary>
    public void BringToFront()
    {
        if (_closed) return; // A closed window cannot be shown again.
        if (WindowState == WindowState.Minimized) WindowState = _lastShownState;
        Show();
        Activate();
        OwnedWindows.Cast<Window>().LastOrDefault()?.Activate();
    }

    /// <summary>Windows is ending the session: the window may close without a question.</summary>
    internal void AllowClose()
    {
        _mayClose = true;
        SavePlacement();
    }

    protected override void OnPreviewKeyDown(KeyEventArgs e)
    {
        // A held key must not repeat an action.
        if (e.Key == Key.Enter && e.IsRepeat) e.Handled = true;
        else if (_main.CurrentPage == AppPage.Home) Home.HandleKey(e);
        base.OnPreviewKeyDown(e);
    }

    protected override async void OnClosing(CancelEventArgs e)
    {
        base.OnClosing(e);
        if (_mayClose) return;
        e.Cancel = true;
        if (_closing) return;
        _closing = true;
        try
        {
            // The question must be visible, and Close cannot be called while this event runs.
            if (WindowState == WindowState.Minimized && _main.TaskbarProgress != null) WindowState = _lastShownState;
            await Dispatcher.Yield(DispatcherPriority.Normal);
            if (!await _main.TryCloseAsync()) return;
            await Dispatcher.Yield(DispatcherPriority.Normal);
            SavePlacement();
            _mayClose = true;
            Close();
        }
        finally
        {
            _closing = false;
        }
    }

    private void OnNavigationChanged(object sender, SelectionChangedEventArgs e)
    {
        if (Navigation.SelectedIndex >= 0) _main.CurrentPage = (AppPage)Navigation.SelectedIndex;
    }

    private void OnNavigationClick(object sender, MouseButtonEventArgs e) => Choose(e.OriginalSource);

    private void OnNavigationKey(object sender, KeyEventArgs e)
    {
        if (e.Key is Key.Enter or Key.Space && !e.IsRepeat) Choose(e.OriginalSource);
    }

    private void Choose(object source)
    {
        if (source is not DependencyObject element || VisualTree.Ancestor<ListBoxItem>(element is Visual ? element : null) is not { } item) return;
        var page = (AppPage)Navigation.ItemContainerGenerator.IndexFromContainer(item);
        _main.CurrentPage = page;
        if (page == AppPage.Home) Home.FocusInput();
    }

    private void OnMainChanged(object? sender, PropertyChangedEventArgs e)
    {
        switch (e.PropertyName)
        {
            case nameof(MainViewModel.CurrentPage):
                ShowPage();
                ShowNotice();
                break;
            case nameof(MainViewModel.Notice):
            case nameof(MainViewModel.ToolStatusText):
            case nameof(MainViewModel.ToolRetryCommand):
                ShowNotice();
                break;
            case nameof(MainViewModel.TaskbarProgress):
                TaskbarItemInfo.ProgressState = _main.TaskbarProgress == null ? TaskbarItemProgressState.None : TaskbarItemProgressState.Normal;
                TaskbarItemInfo.ProgressValue = _main.TaskbarProgress ?? 0;
                break;
        }
    }

    private void ShowPage()
    {
        var page = _main.CurrentPage;
        Navigation.SelectedIndex = (int)page;
        Home.Visibility = page == AppPage.Home ? Visibility.Visible : Visibility.Collapsed;
        Downloads.Visibility = page == AppPage.Downloads ? Visibility.Visible : Visibility.Collapsed;
        Settings.Visibility = page == AppPage.Settings ? Visibility.Visible : Visibility.Collapsed;
    }

    /// <summary>One bar for both kinds: a notice goes before the state of the tools.</summary>
    private void ShowNotice()
    {
        var notice = _main.Notice;
        var tool = notice == null ? _main.ToolStatusText : null;
        var retry = notice == null ? _main.ToolRetryCommand : null;

        NoticeText.Text = notice?.Text ?? "";
        NoticeText.Visibility = notice == null ? Visibility.Collapsed : Visibility.Visible;
        var toolWasHidden = ToolText.Visibility != Visibility.Visible || ToolText.Text.Length == 0;
        ToolText.Text = tool ?? "";
        ToolText.Visibility = tool == null ? Visibility.Collapsed : Visibility.Visible;

        var command = notice?.ActionCommand ?? retry;
        NoticeButton.Command = command;
        if (notice?.ActionText is { } action) NoticeButton.Content = action;
        else if (retry != null) NoticeButton.SetResourceReference(ContentControl.ContentProperty, "ActionRetry");
        NoticeButton.Visibility = command == null ? Visibility.Collapsed : Visibility.Visible;
        NoticeBar.Visibility = notice == null && tool == null ? Visibility.Collapsed : Visibility.Visible;

        // Read at the start and on a failure, not at every percent.
        if (tool != null && (toolWasHidden || (retry != null && !_toolFailureShown))) LiveRegion.Announce(ToolText);
        _toolFailureShown = retry != null;

        if (ReferenceEquals(notice, _shownNotice)) return;
        _shownNotice = notice;
        StartNoticeTimer();
    }

    private void StartNoticeTimer()
    {
        _noticeTimer.Stop();
        if (_shownNotice == null || NoticeBar.IsMouseOver || NoticeBar.IsKeyboardFocusWithin) return;
        _noticeTimer.Interval = TimeSpan.FromSeconds(_shownNotice.ActionCommand == null ? 4 : 8);
        _noticeTimer.Start();
    }

    private void OnNoticeTimeout(object? sender, EventArgs e)
    {
        _noticeTimer.Stop();
        _main.DismissNoticeCommand.Execute(null);
    }

    private void Restore()
    {
        if (_settings.Current.Window is not { Width: > 0, Height: > 0 } saved) return;
        // A place on a screen that is gone is not restored; the window then opens in the middle.
        var screens = new Rect(
            SystemParameters.VirtualScreenLeft,
            SystemParameters.VirtualScreenTop,
            SystemParameters.VirtualScreenWidth,
            SystemParameters.VirtualScreenHeight);
        if (screens.IntersectsWith(new Rect(saved.Left, saved.Top, saved.Width, saved.Height)))
        {
            WindowStartupLocation = WindowStartupLocation.Manual;
            Left = saved.Left;
            Top = saved.Top;
        }

        Width = saved.Width;
        Height = saved.Height;
        if (saved.Maximized) WindowState = _lastShownState = WindowState.Maximized;
    }

    private void SavePlacement()
    {
        var bounds = RestoreBounds;
        if (bounds.IsEmpty) return;
        var placement = new WindowPlacement
        {
            Left = bounds.Left,
            Top = bounds.Top,
            Width = bounds.Width,
            Height = bounds.Height,
            Maximized = _lastShownState == WindowState.Maximized,
        };
        _settings.Update(settings => settings.Window = placement);
    }

    /// <summary>
    /// Keeps the window usable on the screen it opens on: no larger than the work area, and moved onto it when its title
    /// bar would be out of reach, for example after a monitor was removed.
    /// </summary>
    private void FitToScreen()
    {
        var handle = new WindowInteropHelper(this).Handle;
        var monitor = new MonitorInfo { Size = Marshal.SizeOf(typeof(MonitorInfo)) };
        if (!GetMonitorInfo(MonitorFromWindow(handle, MonitorDefaultToNearest), ref monitor)) return;

        var scale = VisualTreeHelper.GetDpi(this);
        var work = monitor.Work;
        var workWidth = (work.Right - work.Left) / scale.DpiScaleX;
        var workHeight = (work.Bottom - work.Top) / scale.DpiScaleY;
        MinWidth = Math.Min(SmallestWidth, workWidth);
        MinHeight = Math.Min(SmallestHeight, workHeight);
        if (WindowState == WindowState.Maximized || !GetWindowRect(handle, out var window)) return;

        var width = Math.Min(window.Right - window.Left, work.Right - work.Left);
        var height = Math.Min(window.Bottom - window.Top, work.Bottom - work.Top);
        var title = new NativeRect { Left = window.Left + 40, Top = window.Top + 4, Right = window.Right - 40, Bottom = window.Top + 24 };
        var reachable = MonitorFromRect(ref title, MonitorDefaultToNull) != IntPtr.Zero;
        var resized = width != window.Right - window.Left || height != window.Bottom - window.Top;
        var firstStart = WindowStartupLocation == WindowStartupLocation.CenterScreen;
        if (reachable && !resized) return;

        var left = reachable && !firstStart ? window.Left : work.Left + ((work.Right - work.Left - width) / 2);
        var top = reachable && !firstStart ? window.Top : work.Top + ((work.Bottom - work.Top - height) / 2);
        left = Math.Max(work.Left, Math.Min(left, work.Right - width));
        top = Math.Max(work.Top, Math.Min(top, work.Bottom - height));
        WindowStartupLocation = WindowStartupLocation.Manual;
        SetWindowPos(handle, IntPtr.Zero, left, top, width, height, NoZOrder | NoActivate);
    }

    /// <summary>Flashes the taskbar button once when the window is not in front.</summary>
    private void Flash()
    {
        if (IsActive) return;
        var info = new FlashInfo
        {
            Size = (uint)Marshal.SizeOf(typeof(FlashInfo)),
            Window = new WindowInteropHelper(this).Handle,
            Flags = FlashTray,
            Count = 1,
        };
        FlashWindowEx(ref info);
    }

    private const uint MonitorDefaultToNull = 0;
    private const uint MonitorDefaultToNearest = 2;
    private const uint NoZOrder = 0x4;
    private const uint NoActivate = 0x10;
    private const uint FlashTray = 0x2;

    [StructLayout(LayoutKind.Sequential)]
    private struct NativeRect
    {
        public int Left;
        public int Top;
        public int Right;
        public int Bottom;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MonitorInfo
    {
        public int Size;
        public NativeRect Monitor;
        public NativeRect Work;
        public uint Flags;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct FlashInfo
    {
        public uint Size;
        public IntPtr Window;
        public uint Flags;
        public uint Count;
        public uint Timeout;
    }

    [DllImport("user32.dll")]
    private static extern IntPtr MonitorFromWindow(IntPtr window, uint flags);

    [DllImport("user32.dll")]
    private static extern IntPtr MonitorFromRect(ref NativeRect rect, uint flags);

    [DllImport("user32.dll", EntryPoint = "GetMonitorInfoW")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetMonitorInfo(IntPtr monitor, ref MonitorInfo info);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetWindowRect(IntPtr window, out NativeRect rect);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int width, int height, uint flags);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool FlashWindowEx(ref FlashInfo info);
}
