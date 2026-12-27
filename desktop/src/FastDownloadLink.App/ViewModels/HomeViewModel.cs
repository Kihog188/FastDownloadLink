using System;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.App.Mvvm;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.Text;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.App.ViewModels;

/// <summary>Link, preview and choice of what to download. UI thread only.</summary>
public sealed class HomeViewModel : ObservableObject
{
    private readonly ILinkAnalyzer _analyzer;
    private readonly EnqueueService _enqueue;
    private readonly DownloadLibrary _library;
    private readonly SettingsStore _settings;
    private readonly IToolSetup _tools;
    private readonly EngineUpdates _engine;
    private readonly IDialogService _dialogs;
    private readonly IShellService _shell;
    private readonly INoticeBoard _notices;
    private readonly Action _showDownloads;

    private string _input = "";
    private ErrorCode? _inputError;
    private bool _noSpace;
    private bool _adding;
    private bool _updated;
    private HomeResult _result = new IdleResult();
    private Platform? _platform;

    /// <summary>The link that the result belongs to.</summary>
    private LinkParseResult.Valid? _link;

    private CancellationTokenSource? _analysis;

    /// <summary>The link was given up because the programs could not be installed; it continues once they are there.</summary>
    private bool _waitsForTools;

    /// <param name="showDownloads">Opens the list of downloads.</param>
    public HomeViewModel(
        ILinkAnalyzer analyzer,
        EnqueueService enqueue,
        DownloadLibrary library,
        SettingsStore settings,
        IToolSetup tools,
        EngineUpdates engine,
        IDialogService dialogs,
        IShellService shell,
        INoticeBoard notices,
        Action<Action> onUiThread,
        Action showDownloads)
    {
        _analyzer = analyzer;
        _enqueue = enqueue;
        _library = library;
        _settings = settings;
        _tools = tools;
        _engine = engine;
        _dialogs = dialogs;
        _shell = shell;
        _notices = notices;
        _showDownloads = showDownloads;

        SubmitCommand = Command.Async(SubmitAsync);
        PasteCommand = Command.Async(PasteAsync);
        ClearCommand = new Command(() => Input = "");
        CancelAnalysisCommand = new Command(CancelAnalysis);
        DownloadCommand = Command.Async(DownloadAsync, () => CanDownload);
        RetryCommand = Command.Async(RetryAsync);
        UpdateEngineCommand = Command.Async(_engine.RunAsync, () => _engine.CanUpdate);

        tools.Changed += () => onUiThread(OnToolsChanged);
        engine.StateChanged += OnEngineStateChanged;
        engine.Succeeded += OnEngineUpdated;
        AppResources.LanguageChanged += (_, _) => OnLanguageChanged();
    }

    /// <summary>Text of the link box. Another link removes the result of the one before.</summary>
    public string Input
    {
        get => _input;
        set
        {
            if (!Set(ref _input, value ?? "")) return;
            OnInputChanged();
        }
    }

    /// <summary>Null while the text is not a link.</summary>
    public string? PlatformName => _platform is { } platform ? ModelText.Name(platform) : null;

    /// <summary>Replaces the platform name below the box.</summary>
    public string? InputError => _inputError is { } code ? ModelText.Error(code) : null;

    /// <summary>The last attempt to download did not fit on the disk. Gone after another choice.</summary>
    public bool NoSpace
    {
        get => _noSpace;
        private set => Set(ref _noSpace, value);
    }

    /// <summary>Show a text instead of the buttons of the error.</summary>
    public bool EngineUpdating => _engine.State != EngineUpdateState.Idle;

    public bool CanDownload => !_adding && _result is SingleResult or ListResult { HasSelection: true };

    public HomeResult Result
    {
        get => _result;
        private set
        {
            if (Set(ref _result, value)) OnDownloadChanged();
        }
    }

    /// <summary>
    /// Enter in the link box: reads the link, tries again after an error, or downloads when the preview is there. The view
    /// must not call it for a repeated key.
    /// </summary>
    public Command SubmitCommand { get; }

    /// <summary>The paste button.</summary>
    public Command PasteCommand { get; }

    public Command ClearCommand { get; }

    /// <summary>Esc: keeps the link. Does nothing when no link is being read.</summary>
    public Command CancelAnalysisCommand { get; }

    public Command DownloadCommand { get; }

    public Command RetryCommand { get; }

    public Command UpdateEngineCommand { get; }

    /// <summary>
    /// Ctrl+V anywhere on the page. Takes the first link of the clipboard and reads it at once.
    /// </summary>
    /// <returns>False when there is no link; the key then keeps its normal meaning.</returns>
    public bool TryPasteLink()
    {
        if (LinkIn(_shell.ReadClipboard()) is not { } url) return false;
        _ = OpenAsync(url);
        return true;
    }

    private static string? LinkIn(string? text) => LinkParser.Parse(text ?? "", fromShare: true) switch
    {
        LinkParseResult.Valid valid => valid.SourceUrl,
        LinkParseResult.PlaylistNotSupported playlist => playlist.SourceUrl,
        LinkParseResult.Unsupported unsupported => unsupported.SourceUrl,
        // Looks like a link of a known site, but is not complete: shown as an error in the box.
        LinkParseResult.Invalid => text!.Trim(),
        _ => null,
    };

    private async Task PasteAsync()
    {
        if (LinkIn(_shell.ReadClipboard()) is { } url) await OpenAsync(url);
        else _notices.Show(new Notice(AppResources.Text("NoticeNoLink")));
    }

    private Task OpenAsync(string url)
    {
        StopAnalysis();
        Input = url;
        SetIdle();
        return SubmitAsync();
    }

    private void OnInputChanged()
    {
        SetInputError(null);
        var parsed = LinkParser.Parse(_input, fromShare: false);
        _platform = parsed switch
        {
            LinkParseResult.Valid valid => valid.Platform,
            LinkParseResult.PlaylistNotSupported => Platform.YouTube,
            LinkParseResult.Unsupported unsupported => unsupported.Platform,
            _ => null,
        };
        Raise(nameof(PlatformName));
        if (_link != null && (parsed as LinkParseResult.Valid)?.NormalizedUrl == _link.NormalizedUrl) return;
        StopAnalysis();
        SetIdle();
    }

    private Task SubmitAsync()
    {
        if (_result is LoadingResult || _input.Trim().Length == 0) return Task.CompletedTask;
        switch (LinkParser.Parse(_input, fromShare: false))
        {
            case LinkParseResult.Valid link when _link?.NormalizedUrl == link.NormalizedUrl && _result is SingleResult or ListResult:
                return CanDownload ? DownloadAsync() : Task.CompletedTask;
            case LinkParseResult.Valid when _result is ErrorResult error && !error.Code.IsRetryable():
                return Task.CompletedTask;
            case LinkParseResult.Valid link when EngineUpdating && _result is ErrorResult && _link?.NormalizedUrl == link.NormalizedUrl:
                return Task.CompletedTask; // Worth another attempt only after the update, which replaces the buttons meanwhile.
            case LinkParseResult.Valid link:
                // Also during an update: the installed version stays usable until the new one is ready.
                return AnalyzeAsync(link);
            case LinkParseResult.PlaylistNotSupported:
                SetInputError(ErrorCode.PlaylistNotSupported);
                return Task.CompletedTask;
            case LinkParseResult.Unsupported:
                Result = new ErrorResult(ErrorCode.UnsupportedUrl, ActionsFor);
                return Task.CompletedTask;
            default:
                SetInputError(ErrorCode.InvalidUrl);
                return Task.CompletedTask;
        }
    }

    private Task RetryAsync() => _link is { } link && _result is not LoadingResult ? AnalyzeAsync(link) : Task.CompletedTask;

    private async Task AnalyzeAsync(LinkParseResult.Valid link)
    {
        StopAnalysis();
        var analysis = new CancellationTokenSource();
        _analysis = analysis;
        _link = link;
        _updated = false;
        NoSpace = false;
        Result = new LoadingResult();
        HomeResult result;
        try
        {
            var content = await _analyzer.FetchAsync(link, analysis.Token);
            result = content is LinkContent.FileList list
                ? new ListResult(list.List, _library.DownloadedIds(list.List.Items[0].ExtractorKey), OnSelectionChanged)
                : new SingleResult(((LinkContent.Single)content).Info, _settings.Current.LastChoice, OnSelectionChanged);
        }
        catch (OperationCanceledException)
        {
            return; // Whoever cancelled has set the result.
        }
        catch (AppException e) when (ToolsUnavailableException.IsCauseOf(e))
        {
            if (_analysis != analysis) return;
            _analysis = null;
            _waitsForTools = true;
            Result = new IdleResult();
            return;
        }
        catch (AppException e)
        {
            if (_analysis != analysis) return;
            _analysis = null;
            Result = new ErrorResult(e.Code, ActionsFor);
            return;
        }

        if (_analysis != analysis) return;
        _analysis = null;
        Result = result;
    }

    private void CancelAnalysis()
    {
        if (_result is not LoadingResult) return;
        StopAnalysis();
        SetIdle();
    }

    /// <summary>The source is not disposed: the analysis may still be using its token.</summary>
    private void StopAnalysis()
    {
        var analysis = _analysis;
        _analysis = null;
        analysis?.Cancel();
    }

    private void SetIdle()
    {
        _link = null;
        _waitsForTools = false;
        NoSpace = false;
        if (_result is not IdleResult) Result = new IdleResult();
    }

    /// <summary>
    /// An update of yt-dlp only helps with errors that it caused itself, so not for a source that is read without it.
    /// </summary>
    private IReadOnlyList<ActionItem> ActionsFor(ErrorResult error)
    {
        var actions = new List<ActionItem>();
        if (_link == null || !error.Code.IsRetryable()) return actions;
        actions.Add(new ActionItem(AppResources.Text("ActionRetry"), RetryCommand));
        if (!error.Code.SuggestsEngineUpdate() || _updated || _link.Target.Kind != LinkTargetKind.Engine) return actions;
        var update = new ActionItem(AppResources.Text("ActionUpdate"), UpdateEngineCommand);
        actions.Insert(error.Code == ErrorCode.ExtractorError ? 0 : 1, update);
        return actions;
    }

    private async Task DownloadAsync()
    {
        if (!CanDownload) return;
        var result = _result;
        var link = _link!;
        SetAdding(true);
        try
        {
            // Looks at files and free space, which can take long on some drives.
            var added = result switch
            {
                SingleResult single => await AddAsync(single, link),
                ListResult list => await Task.Run(() => _enqueue.AddFiles(list.Selection)),
                _ => null,
            };
            if (added == null || _result != result) return;
            NoSpace = added.Status == EnqueueStatus.NotEnoughSpace;
            if (added.Status != EnqueueStatus.Added) return;
        }
        finally
        {
            SetAdding(false);
        }

        Input = "";
        _notices.Show(new Notice(AppResources.Text("NoticeAdded"), AppResources.Text("NoticeView"), new Command(_showDownloads)));
    }

    /// <returns>Null when the user decided against it.</returns>
    private async Task<EnqueueResult?> AddAsync(SingleResult single, LinkParseResult.Valid link)
    {
        var option = single.SelectedOption;
        Task<EnqueueResult> Add(bool force) =>
            Task.Run(() => _enqueue.Add(single.Info, link, option.Choice, option.EstimatedBytes, force));

        var result = await Add(force: false);
        if (result.Status != EnqueueStatus.AlreadyDownloaded) return result;
        switch (_dialogs.AskAlreadyDownloaded(single.Info.Kind == ContentKind.Archive))
        {
            case AlreadyDownloadedChoice.DownloadAgain:
                return await Add(force: true);
            case AlreadyDownloadedChoice.Open:
                if (await _shell.OpenFileAsync(result.Existing!.FilePath!) == OpenFileResult.Refused)
                {
                    _notices.Show(new Notice(AppResources.Text("ErrorUnsupportedFile")));
                }

                return null;
            default:
                return null;
        }
    }

    private void SetAdding(bool adding)
    {
        _adding = adding;
        OnDownloadChanged();
    }

    private void SetInputError(ErrorCode? code)
    {
        if (_inputError == code) return;
        _inputError = code;
        Raise(nameof(InputError));
    }

    private void OnSelectionChanged()
    {
        NoSpace = false;
        OnDownloadChanged();
    }

    private void OnDownloadChanged()
    {
        Raise(nameof(CanDownload));
        DownloadCommand.RaiseCanExecuteChanged();
    }

    private void OnToolsChanged()
    {
        UpdateEngineCommand.RaiseCanExecuteChanged();
        if (!_waitsForTools || !_tools.Has(ToolNeeds.Engine)) return;
        _waitsForTools = false;
        if (_link is { } link) _ = AnalyzeAsync(link);
    }

    private void OnEngineStateChanged()
    {
        Raise(nameof(EngineUpdating));
        UpdateEngineCommand.RaiseCanExecuteChanged();
    }

    private void OnEngineUpdated()
    {
        _updated = true;
        (_result as ErrorResult)?.RefreshActions();
    }

    private void OnLanguageChanged()
    {
        Raise(nameof(PlatformName));
        Raise(nameof(InputError));
        _result.OnLanguageChanged();
    }
}
