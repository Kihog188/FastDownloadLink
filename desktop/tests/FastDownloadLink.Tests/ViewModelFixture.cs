using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.ViewModels;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Tools;
using Xunit;

namespace FastDownloadLink.Tests;

/// <summary>Runs a test on one thread that also runs everything posted to it, like the UI thread of the app.</summary>
internal sealed class UiThread : SynchronizationContext
{
    private readonly BlockingCollection<Action> _work = new();
    private readonly int _thread = Thread.CurrentThread.ManagedThreadId;

    public static void Run(Func<UiThread, Task> test)
    {
        var previous = Current;
        var ui = new UiThread();
        SetSynchronizationContext(ui);
        try
        {
            var task = test(ui);
            task.ContinueWith(_ => ui.Do(() => { }), TaskScheduler.Default);
            var limit = Stopwatch.StartNew();
            while (!task.IsCompleted)
            {
                Assert.True(limit.Elapsed < TimeSpan.FromSeconds(60), "Timed out");
                if (ui._work.TryTake(out var action, 1000)) action();
            }

            task.GetAwaiter().GetResult();
        }
        finally
        {
            SetSynchronizationContext(previous);
        }
    }

    public override void Post(SendOrPostCallback d, object? state) => _work.Add(() => d(state));

    public void Do(Action action) => _work.Add(action);

    /// <summary>Runs posted work inside of other work, like a modal dialog.</summary>
    public void RunUntil(Func<bool> condition)
    {
        var limit = Stopwatch.StartNew();
        while (!condition())
        {
            Assert.True(limit.Elapsed < TimeSpan.FromSeconds(20), "Timed out");
            if (_work.TryTake(out var action, 10)) action();
        }
    }

    public void Check() => Assert.Equal(_thread, Thread.CurrentThread.ManagedThreadId);
}

internal sealed class FakeAnalyzer : ILinkAnalyzer
{
    public List<(LinkParseResult.Valid Link, TaskCompletionSource<LinkContent> Result, CancellationToken Token)> Calls { get; } = new();

    public Task<LinkContent> FetchAsync(LinkParseResult.Valid link, CancellationToken cancellationToken)
    {
        var result = new TaskCompletionSource<LinkContent>();
        cancellationToken.Register(() => result.TrySetCanceled());
        Calls.Add((link, result, cancellationToken));
        return result.Task;
    }
}

internal sealed class FakeToolSetup : IToolSetup
{
    public event Action? Changed;

    public ToolSetupState State { get; private set; } = ToolSetupState.Ready;

    public int Percent { get; private set; }

    public int Retries { get; private set; }

    public bool Has(ToolNeeds needs) => State == ToolSetupState.Ready;

    public void Retry() => Retries++;

    public void Set(ToolSetupState state, int percent = 0)
    {
        (State, Percent) = (state, percent);
        Changed?.Invoke();
    }
}

internal sealed class FakeDialogs : IDialogService
{
    public Func<CloseRequest, bool> OnClose { get; set; } = _ => throw new InvalidOperationException();

    public Func<bool, AlreadyDownloadedChoice> OnDownloaded { get; set; } = _ => throw new InvalidOperationException();

    public DeleteChoice Delete { get; set; }

    public string? Folder { get; set; }

    public bool ConfirmClose(CloseRequest request) => OnClose(request);

    public AlreadyDownloadedChoice AskAlreadyDownloaded(bool isArchive) => OnDownloaded(isArchive);

    public DeleteChoice AskDelete() => Delete;

    public string? StartFolder { get; private set; }

    public string? ChooseFolder(string? start)
    {
        StartFolder = start;
        return Folder;
    }
}

internal sealed class FakeShell : IShellService
{
    public string? Clipboard { get; set; }

    public List<string> Opened { get; } = new();

    public string? ReadClipboard() => Clipboard;

    public bool WriteClipboard(string text)
    {
        Clipboard = text;
        return true;
    }

    public OpenFileResult OpenResult { get; set; } = OpenFileResult.Opened;

    public bool HasBrowser { get; set; } = true;

    public Task<OpenFileResult> OpenFileAsync(string path)
    {
        Opened.Add(path);
        return Task.FromResult(OpenResult);
    }

    public Task<bool> ShowInFolderAsync(string folder, string? path)
    {
        Opened.Add("folder " + folder + "|" + path);
        return Task.FromResult(Directory.Exists(folder));
    }

    public Task<bool> OpenWebPageAsync(string httpsUrl)
    {
        Opened.Add(httpsUrl);
        return Task.FromResult(HasBrowser);
    }
}

/// <summary>All view models on a real queue with controlled downloads. Texts are resource keys, as no app is running.</summary>
internal sealed class ViewModelFixture : IDisposable
{
    private readonly UiThread _ui;

    private ViewModelFixture(UiThread ui)
    {
        _ui = ui;
        Engine = new EngineUpdates(
            () => EngineVersion,
            onNewVersion =>
            {
                OnNewVersion = onNewVersion;
                return (Update = new TaskCompletionSource<YtDlpUpdateResult>()).Task;
            },
            ui.Do,
            Notices,
            e => Logged.Add(e));
        Home = new HomeViewModel(
            Analyzer, Q.Enqueue, Q.Library, Q.Settings, Tools, Engine, Dialogs, Shell, Notices, ui.Do,
            () => Main!.CurrentPage = AppPage.Downloads);
        Downloads = new DownloadsViewModel(Q.Queue, Q.Library, Engine, Dialogs, Shell, Notices, ui.Do, () => Now);
        Settings = new SettingsViewModel(Q.Settings, Tools, Engine, Dialogs, Shell, Notices, ui.Do, Languages.Add, "0.1.0");
        Main = new MainViewModel(Home, Downloads, Settings, Q.Queue, Tools, Notices, Dialogs, ui.Do);
    }

    public QueueFixture Q { get; } = new(loadWait: TimeSpan.FromMilliseconds(100));

    public FakeAnalyzer Analyzer { get; } = new();

    public FakeToolSetup Tools { get; } = new();

    public FakeDialogs Dialogs { get; } = new();

    public FakeShell Shell { get; } = new();

    public NoticeBoard Notices { get; } = new();

    public List<AppException> Logged { get; } = new();

    public List<AppLanguage> Languages { get; } = new();

    public DateTime Now { get; set; } = DateTime.Now;

    public string? EngineVersion { get; set; } = "2026.01.02";

    public Action? OnNewVersion { get; private set; }

    public TaskCompletionSource<YtDlpUpdateResult>? Update { get; private set; }

    public EngineUpdates Engine { get; }

    public HomeViewModel Home { get; }

    public DownloadsViewModel Downloads { get; }

    public SettingsViewModel Settings { get; }

    public MainViewModel Main { get; }

    public static void Run(Func<ViewModelFixture, Task> test) => UiThread.Run(async ui =>
    {
        var fixture = new ViewModelFixture(ui);
        try
        {
            await fixture.Q.Queue.LoadAsync();
            fixture.Downloads.OnLoaded();
            fixture.Q.Queue.Start();
            await test(fixture);
        }
        finally
        {
            fixture.Dispose();
        }
    });

    public void Dispose() => Q.Dispose();

    /// <summary>Waits while the posted work continues.</summary>
    public async Task UntilAsync(Func<bool> condition)
    {
        await FakeTools.UntilAsync(condition);
        _ui.Check();
    }

    public async Task<T> ResultAsync<T>()
        where T : HomeResult
    {
        await UntilAsync(() => Home.Result is T);
        return (T)Home.Result;
    }

    public static MediaInfo Info(string id = "1", string? archive = null, Platform platform = Platform.YouTube, bool available = true, long? size = null) => new(
        id, platform.ToString(), "https://example.com/" + id, platform, "Title " + id, "Người đăng", null, 75,
        archive != null ? Array.Empty<MediaFormat>() : new[] { new MediaFormat("18", "mp4", 720, "avc1", "mp4a", 1_000_000, null) },
        archive != null, size, archiveType: archive, available: available, fileName: archive == null ? null : "Title " + id);

    /// <summary>Types a link and answers the analysis.</summary>
    public async Task<HomeResult> OpenAsync(string url, LinkContent? content = null)
    {
        Home.Input = url;
        Home.SubmitCommand.Execute();
        Analyzer.Calls.Last().Result.SetResult(content ?? new LinkContent.Single(Info()));
        await UntilAsync(() => Home.Result is not LoadingResult);
        return Home.Result;
    }

    public async Task<ErrorResult> FailAsync(string url, ErrorCode code, Exception? cause = null)
    {
        Home.Input = url;
        Home.SubmitCommand.Execute();
        Analyzer.Calls.Last().Result.SetException(new AppException(code, "test", cause));
        return await ResultAsync<ErrorResult>();
    }
}
