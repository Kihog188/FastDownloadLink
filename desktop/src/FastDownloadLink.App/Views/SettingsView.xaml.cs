using System;
using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Threading;
using FastDownloadLink.App.ViewModels;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.App.Views;

public partial class SettingsView : UserControl
{
    private SettingsViewModel? _settings;

    public SettingsView()
    {
        InitializeComponent();
        DataContextChanged += OnDataContextChanged;
    }

    private void OnDataContextChanged(object sender, DependencyPropertyChangedEventArgs e)
    {
        if (_settings != null) _settings.PropertyChanged -= OnSettingsChanged;
        _settings = e.NewValue as SettingsViewModel;
        if (_settings == null) return;
        _settings.PropertyChanged += OnSettingsChanged;
        ShowPage();
    }

    private void OnSettingsChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(SettingsViewModel.SubPage)) ShowPage();
        else if (e.PropertyName == nameof(SettingsViewModel.SelectedLicense)) ShowLicense();
    }

    private void ShowPage()
    {
        // The focused button goes away with its page.
        var hadFocus = IsKeyboardFocusWithin;
        var page = _settings!.SubPage;
        MainPage.Visibility = page == null ? Visibility.Visible : Visibility.Collapsed;
        LicensesPage.Visibility = page == SettingsSubPage.Licenses ? Visibility.Visible : Visibility.Collapsed;
        TextPage.Visibility = page == SettingsSubPage.LicenseText ? Visibility.Visible : Visibility.Collapsed;
        ShowLicense();
        if (!hadFocus) return;
        IInputElement target = page switch
        {
            SettingsSubPage.Licenses => LicensesBack,
            SettingsSubPage.LicenseText => TextBack,
            _ => LicensesRow,
        };
        Dispatcher.BeginInvoke(DispatcherPriority.Input, new Action(() => target.Focus()));
    }

    private void ShowLicense()
    {
        var license = _settings!.SubPage == SettingsSubPage.LicenseText ? _settings.SelectedLicense : null;
        LicenseTitle.Text = license?.Name ?? "";
        LicenseText.Text = license?.Text ?? "";
        LicenseText.ScrollToHome();
    }

    private void OnLanguageClick(object sender, RoutedEventArgs e) => OpenChoices(
        LanguageValue,
        _settings!.Language,
        value => _settings.Language = value,
        (AppLanguage.System, "LanguageSystem", null),
        (AppLanguage.Vietnamese, "LanguageVi", null),
        (AppLanguage.English, "LanguageEn", null));

    private void OnFormatClick(object sender, RoutedEventArgs e) => OpenChoices(
        FormatValue,
        _settings!.VideoFormat,
        value => _settings.VideoFormat = value,
        (VideoContainer.Mp4, null, "MP4"),
        (VideoContainer.Mkv, null, "MKV"));

    /// <summary>A menu of one choice below the current value. Each entry has a text key or a fixed text.</summary>
    private void OpenChoices<T>(UIElement below, T current, Action<T> choose, params (T Value, string? Key, string? Text)[] choices)
        where T : struct, Enum
    {
        var menu = new ContextMenu { PlacementTarget = below, Placement = PlacementMode.Bottom };
        foreach (var (value, key, text) in choices)
        {
            var item = new MenuItem { IsChecked = value.Equals(current), Header = text };
            item.SetResourceReference(StyleProperty, "ChoiceMenuItem");
            if (key != null) item.SetResourceReference(HeaderedItemsControl.HeaderProperty, key);
            item.Click += (_, _) => choose(value);
            menu.Items.Add(item);
            if (item.IsChecked) menu.Opened += (_, _) => Keyboard.Focus(item);
        }

        menu.IsOpen = true;
    }
}
