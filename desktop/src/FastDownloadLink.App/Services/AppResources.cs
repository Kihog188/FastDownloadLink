using System;
using System.Globalization;
using System.Linq;
using System.Windows;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.App.Services;

/// <summary>
/// Swaps the colour and text dictionaries while the app runs. Views follow through DynamicResource; text built in code
/// has to be built again on <see cref="LanguageChanged"/>. UI thread only.
/// </summary>
public static class AppResources
{
    // Read before anything changes the culture of the thread.
    private static readonly CultureInfo SystemCulture = CultureInfo.CurrentUICulture;

    public static event EventHandler? ThemeChanged;

    public static event EventHandler? LanguageChanged;

    /// <summary>False until the first <see cref="ApplyTheme"/>, like the dictionary named in App.xaml.</summary>
    public static bool IsDark { get; private set; }

    /// <summary>Culture of the displayed language: numbers, sizes and dates shown to the user use it.</summary>
    public static CultureInfo Culture { get; private set; } = CultureInfo.GetCultureInfo("en-US");

    public static void ApplyTheme(bool dark)
    {
        if (dark == IsDark) return;
        Replace("Themes/Theme.", dark ? "Dark" : "Light");
        IsDark = dark;
        ThemeChanged?.Invoke(null, EventArgs.Empty);
    }

    public static void ApplyLanguage(AppLanguage language)
    {
        var vietnamese = language == AppLanguage.Vietnamese
            || (language == AppLanguage.System && SystemCulture.TwoLetterISOLanguageName == "vi");
        var culture = CultureInfo.GetCultureInfo(vietnamese ? "vi-VN" : "en-US");
        if (culture.Equals(Culture)) return;
        Replace("Strings/Strings.", vietnamese ? "vi" : "en");
        Culture = culture;
        LanguageChanged?.Invoke(null, EventArgs.Empty);
    }

    /// <summary>Text in the current language. Returns the key itself when there is no running application.</summary>
    public static string Text(string key) => Application.Current?.TryFindResource(key) as string ?? key;

    public static string Text(string key, params object[] args) => string.Format(Culture, Text(key), args);

    private static void Replace(string prefix, string name)
    {
        var dictionaries = Application.Current.Resources.MergedDictionaries;
        var next = new ResourceDictionary
        {
            Source = new Uri("/FastDownloadLink;component/" + prefix + name + ".xaml", UriKind.Relative),
        };
        var current = dictionaries.FirstOrDefault(d =>
            d.Source?.OriginalString.IndexOf(prefix, StringComparison.OrdinalIgnoreCase) >= 0);
        if (current is null)
        {
            dictionaries.Insert(0, next);
        }
        else
        {
            dictionaries[dictionaries.IndexOf(current)] = next;
        }
    }
}
