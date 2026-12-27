using System;
using System.IO;
using System.Security;
using Microsoft.Win32;

namespace FastDownloadLink.App.Services;

/// <summary>Follows the light or dark setting that Windows has for apps.</summary>
public sealed class SystemTheme : IDisposable
{
    private const string Key = @"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize";

    private readonly Action<Action> _onUiThread;
    private readonly Action<bool> _apply;

    /// <summary>Applies the current setting at once and every later change.</summary>
    /// <param name="onUiThread">Runs an action on the UI thread.</param>
    /// <param name="apply">Receives true for dark; called on the UI thread.</param>
    public SystemTheme(Action<Action> onUiThread, Action<bool> apply)
    {
        _onUiThread = onUiThread;
        _apply = apply;
        apply(IsDark());
        SystemEvents.UserPreferenceChanged += OnPreferenceChanged;
    }

    public void Dispose() => SystemEvents.UserPreferenceChanged -= OnPreferenceChanged;

    private static bool IsDark()
    {
        try
        {
            return Registry.GetValue(Key, "AppsUseLightTheme", 1) is 0;
        }
        catch (Exception e) when (e is SecurityException or IOException)
        {
            return false;
        }
    }

    private void OnPreferenceChanged(object sender, UserPreferenceChangedEventArgs e)
    {
        if (e.Category == UserPreferenceCategory.General) _onUiThread(() => _apply(IsDark()));
    }
}
