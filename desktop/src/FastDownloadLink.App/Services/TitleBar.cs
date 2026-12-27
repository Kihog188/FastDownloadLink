using System;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;

namespace FastDownloadLink.App.Services;

/// <summary>Keeps the title bar drawn by Windows light or dark with the app. Older Windows versions keep it light.</summary>
public static class TitleBar
{
    private const int DarkMode = 20;
    private const int DarkModeBefore20H1 = 19;
    private const int WmSetIcon = 0x80;
    private const int WmNcActivate = 0x86;
    private const int GwlExStyle = -20;
    private const int WsExDialogModalFrame = 0x1;

    /// <summary>Call in the constructor of a window.</summary>
    public static void Follow(Window window)
    {
        void Update(object? sender, EventArgs e) => Apply(window);

        window.SourceInitialized += Update;
        AppResources.ThemeChanged += Update;
        window.Closed += (_, _) => AppResources.ThemeChanged -= Update;
    }

    /// <summary>Removes the app icon from the title bar of a dialog. The window handle must exist.</summary>
    public static void HideIcon(Window window)
    {
        var handle = new WindowInteropHelper(window).Handle;
        SetWindowLong(handle, GwlExStyle, GetWindowLong(handle, GwlExStyle) | WsExDialogModalFrame);
        SendMessage(handle, WmSetIcon, IntPtr.Zero, IntPtr.Zero);
        SendMessage(handle, WmSetIcon, new IntPtr(1), IntPtr.Zero);
    }

    private static void Apply(Window window)
    {
        var handle = new WindowInteropHelper(window).Handle;
        if (handle == IntPtr.Zero) return;
        var dark = AppResources.IsDark ? 1 : 0;
        if (DwmSetWindowAttribute(handle, DarkMode, ref dark, sizeof(int)) != 0)
        {
            DwmSetWindowAttribute(handle, DarkModeBefore20H1, ref dark, sizeof(int));
        }

        // Windows 10 repaints a visible title bar only when its activation state changes.
        if (!window.IsVisible) return;
        SendMessage(handle, WmNcActivate, new IntPtr(window.IsActive ? 0 : 1), IntPtr.Zero);
        SendMessage(handle, WmNcActivate, new IntPtr(window.IsActive ? 1 : 0), IntPtr.Zero);
    }

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr window, int attribute, ref int value, int size);

    [DllImport("user32.dll", EntryPoint = "SendMessageW")]
    private static extern IntPtr SendMessage(IntPtr window, int message, IntPtr wParam, IntPtr lParam);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongW")]
    private static extern int GetWindowLong(IntPtr window, int index);

    [DllImport("user32.dll", EntryPoint = "SetWindowLongW")]
    private static extern int SetWindowLong(IntPtr window, int index, int value);
}
