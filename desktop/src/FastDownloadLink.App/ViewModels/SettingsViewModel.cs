using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using FastDownloadLink.App.Mvvm;
using FastDownloadLink.App.Services;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.App.ViewModels;

public enum SettingsSubPage
{
    Licenses,
    LicenseText,
}

/// <summary>UI thread only.</summary>
public sealed class SettingsViewModel : ObservableObject
{
    private const string SourceUrl = "https://github.com/Kihog188/FastDownloadLink";

    private readonly SettingsStore _settings;
    private readonly EngineUpdates _engine;
    private readonly IDialogService _dialogs;
    private readonly INoticeBoard _notices;
    private readonly Action<AppLanguage> _applyLanguage;
    private readonly IShellService _shell;
    private SettingsSubPage? _subPage;
    private bool _choosingFolder;
    private LicenseEntry? _selectedLicense;

    /// <param name="applyLanguage">Changes the language of the running app.</param>
    public SettingsViewModel(
        SettingsStore settings,
        IToolSetup tools,
        EngineUpdates engine,
        IDialogService dialogs,
        IShellService shell,
        INoticeBoard notices,
        Action<Action> onUiThread,
        Action<AppLanguage> applyLanguage,
        string appVersion)
    {
        _settings = settings;
        _engine = engine;
        _dialogs = dialogs;
        _shell = shell;
        _notices = notices;
        _applyLanguage = applyLanguage;
        AppVersion = appVersion;

        ChooseFolderCommand = Command.Async(ChooseFolderAsync);
        UpdateEngineCommand = Command.Async(_engine.RunAsync, () => CanUpdateEngine);
        OpenSourceCommand = Command.Async(OpenSourceAsync);
        OpenLicensesCommand = new Command(() => SubPage = SettingsSubPage.Licenses);
        OpenLicenseCommand = new Command(OpenLicense);
        BackCommand = new Command(Back);

        tools.Changed += () => onUiThread(OnEngineChanged);
        engine.StateChanged += OnEngineChanged;
        AppResources.LanguageChanged += (_, _) => Raise(nameof(EngineText));
    }

    public AppLanguage Language
    {
        get => _settings.Current.Language;
        set
        {
            if (value == Language) return;
            _settings.Update(settings => settings.Language = value);
            _applyLanguage(value);
            Raise();
        }
    }

    /// <summary>For items added from now on.</summary>
    public VideoContainer VideoFormat
    {
        get => _settings.Current.VideoContainer;
        set
        {
            if (value == VideoFormat) return;
            _settings.Update(settings => settings.VideoContainer = value);
            Raise();
        }
    }

    public string DownloadFolder => _settings.DownloadFolder;

    /// <summary>The version, "Not installed", or what is going on.</summary>
    public string EngineText => _engine.State switch
    {
        EngineUpdateState.Checking => AppResources.Text("EngineChecking"),
        EngineUpdateState.Updating => AppResources.Text("StatusUpdating"),
        _ => _engine.Version ?? AppResources.Text("EngineMissing"),
    };

    public bool CanUpdateEngine => _engine.CanUpdate;

    public string AppVersion { get; }

    /// <summary>Null for the settings themselves.</summary>
    public SettingsSubPage? SubPage
    {
        get => _subPage;
        private set => Set(ref _subPage, value);
    }

    public IReadOnlyList<LicenseEntry> Licenses => LicenseEntry.All;

    /// <summary>Set while <see cref="SubPage"/> is LicenseText.</summary>
    public LicenseEntry? SelectedLicense
    {
        get => _selectedLicense;
        private set => Set(ref _selectedLicense, value);
    }

    public Command ChooseFolderCommand { get; }

    public Command UpdateEngineCommand { get; }

    public Command OpenSourceCommand { get; }

    public Command OpenLicensesCommand { get; }

    /// <summary>Takes a <see cref="LicenseEntry"/>.</summary>
    public Command OpenLicenseCommand { get; }

    public Command BackCommand { get; }

    /// <summary>The saved settings were read later than usual, or not at all.</summary>
    internal void OnLoaded()
    {
        Raise("");
        if (!_settings.IsLoaded) _notices.Show(new Notice(AppResources.Text("NoticeFileInUse")));
    }

    /// <summary>The next visit starts with the settings themselves.</summary>
    internal void CloseSubPage()
    {
        SubPage = null;
        SelectedLicense = null;
    }

    private void OpenLicense(object? parameter)
    {
        if (parameter is not LicenseEntry license) return;
        SelectedLicense = license;
        SubPage = SettingsSubPage.LicenseText;
    }

    private void Back()
    {
        if (SubPage == SettingsSubPage.LicenseText) SubPage = SettingsSubPage.Licenses;
        else CloseSubPage();
    }

    private async Task OpenSourceAsync()
    {
        if (!await _shell.OpenWebPageAsync(SourceUrl)) _notices.Show(new Notice(AppResources.Text("ErrorUnknown")));
    }

    private async Task ChooseFolderAsync()
    {
        if (_choosingFolder) return;
        _choosingFolder = true;
        string? folder;
        try
        {
            var current = DownloadFolder;
            folder = _dialogs.ChooseFolder(await Task.Run(() => FolderAccess.NearestExisting(current)));
        }
        finally
        {
            _choosingFolder = false;
        }

        if (folder == null) return;
        if (!await Task.Run(() => FolderAccess.IsWritable(folder)))
        {
            _notices.Show(new Notice(AppResources.Text("NoticeFolderDenied")));
            return;
        }

        _settings.Update(settings => settings.DownloadFolder = folder);
        Raise(nameof(DownloadFolder));
    }

    private void OnEngineChanged()
    {
        Raise(nameof(EngineText));
        Raise(nameof(CanUpdateEngine));
        UpdateEngineCommand.RaiseCanExecuteChanged();
    }
}
