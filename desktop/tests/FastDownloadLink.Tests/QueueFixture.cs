using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Tests;

/// <summary>One download that ends when the test says so.</summary>
internal sealed class FakeDownload
{
    private readonly TaskCompletionSource<string> _result = new(TaskCreationOptions.RunContinuationsAsynchronously);

    public FakeDownload(DownloadItem item, string directory, Action<DownloadProgress> progress, Action processing, CancellationToken token)
    {
        Item = item;
        Directory = directory;
        Report = progress;
        Process = processing;
        token.Register(() =>
        {
            CancelledOn = Thread.CurrentThread.ManagedThreadId;
            _result.TrySetCanceled();
        });
    }

    public DownloadItem Item { get; }

    public string Directory { get; }

    public Action<DownloadProgress> Report { get; }

    public Action Process { get; }

    public Task<string> Result => _result.Task;

    /// <summary>Thread that ran the work of the cancellation.</summary>
    public int? CancelledOn { get; private set; }

    /// <summary>Does nothing when it has ended already.</summary>
    public void Finish(string content = "content", string name = "media.mp4")
    {
        if (Result.IsCompleted) return;
        var path = Path.Combine(Directory, name);
        File.WriteAllText(path, content);
        _result.TrySetResult(path);
    }

    public void Fail(ErrorCode code, Exception? cause = null) => _result.TrySetException(new AppException(code, "test", cause));
}

internal sealed class FakeDownloader : IItemDownloader
{
    private readonly List<FakeDownload> _all = new();

    public Func<DownloadItem, bool> Allows { get; set; } = _ => true;

    public List<string> Forgotten { get; } = new();

    public IReadOnlyList<FakeDownload> All
    {
        get
        {
            lock (_all) return _all.ToList();
        }
    }

    public bool CanStart(DownloadItem item) => Allows(item);

    public Task<string> DownloadAsync(
        DownloadItem item, string workingDirectory, Action<DownloadProgress> onProgress, Action onProcessing, CancellationToken cancellationToken)
    {
        var download = new FakeDownload(item, workingDirectory, onProgress, onProcessing, cancellationToken);
        lock (_all) _all.Add(download);
        return download.Result;
    }

    public void Forget(DownloadItem item)
    {
        lock (_all) Forgotten.Add(item.EngineUrl);
    }

    /// <summary>The nth start of all items. Two that start together come in any order.</summary>
    public async Task<FakeDownload> StartAsync(int number)
    {
        await FakeTools.UntilAsync(() => All.Count >= number);
        return All[number - 1];
    }

    /// <summary>The newest start of one item.</summary>
    public async Task<FakeDownload> StartAsync(string title)
    {
        await FakeTools.UntilAsync(() => All.Any(download => download.Item.Title == title));
        return All.Last(download => download.Item.Title == title);
    }
}

/// <summary>A queue on disk with downloads controlled by the test.</summary>
internal sealed class QueueFixture : IDisposable
{
    public QueueFixture(TestFolder? folder = null, TimeSpan? loadWait = null, bool holdSweep = false)
    {
        Folder = folder ?? new TestFolder();
        Store = new DownloadStore(ListPath, TimeSpan.FromMilliseconds(500), loadWait);
        Settings = new SettingsStore(Folder.Combine("data", "settings.json"));
        Settings.Update(settings => settings.DownloadFolder ??= Folder.Combine("Tải về"));
        Log = new ErrorLog(LogPath, "1", () => null);
        Queue = new DownloadQueue(
            Store, Downloader, new FileSaver(), Log, Folder.Combine("data"), () => Settings.DownloadFolder, () => Now,
            TimeSpan.FromMilliseconds(30), TimeSpan.FromMilliseconds(10),
            async directory =>
            {
                DeletedOn = Thread.CurrentThread.ManagedThreadId;
                if (HoldDelete != null) await HoldDelete.Task;
                await WorkDirectory.DeleteAsync(directory);
            },
            async (path, isUsed) =>
            {
                if (holdSweep) await SweepAllowed.Task;
                return await WorkDirectory.SweepAsync(path, Folder.Combine("data"), isUsed);
            });
        Library = new DownloadLibrary(Queue, path =>
        {
            if (InUse) return Task.FromResult(DeleteResult.InUse);
            File.Delete(path);
            return Task.FromResult(DeleteResult.Deleted);
        });
        Enqueue = new EnqueueService(Queue, Library, Settings, _ => FreeBytes);
        Queue.AllEnded += () => AllEnded++;
    }

    /// <summary>Set to keep partial files from being deleted until the task ends, like a slow drive.</summary>
    public TaskCompletionSource<bool>? HoldDelete { get; set; }

    /// <summary>Thread that began to delete partial files last.</summary>
    public int? DeletedOn { get; private set; }

    public TaskCompletionSource<bool> SweepAllowed { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);

    public TestFolder Folder { get; }

    public DownloadStore Store { get; }

    public SettingsStore Settings { get; }

    public ErrorLog Log { get; }

    public FakeDownloader Downloader { get; } = new();

    public DownloadQueue Queue { get; }

    public DownloadLibrary Library { get; }

    public EnqueueService Enqueue { get; }

    public DateTimeOffset Now { get; set; } = DateTimeOffset.UtcNow;

    public long? FreeBytes { get; set; }

    public bool InUse { get; set; }

    public int AllEnded { get; private set; }

    public string ListPath => Folder.Combine("data", "downloads.json");

    public string LogPath => Folder.Combine("data", "error.log");

    public string Target => Settings.DownloadFolder;

    public static async Task<QueueFixture> StartedAsync()
    {
        var fixture = new QueueFixture();
        await fixture.Queue.LoadAsync();
        fixture.Queue.Start();
        return fixture;
    }

    public void Dispose()
    {
        Queue.StopAsync(TimeSpan.FromSeconds(5)).Wait();
        Queue.Dispose();
        Folder.Dispose();
    }

    public DownloadItem Item(string title, Platform platform = Platform.YouTube) => new()
    {
        Title = title,
        Platform = platform,
        EngineUrl = "https://example.com/" + title,
        SourceUrl = "https://example.com/source/" + title,
        ExtractorKey = platform.ToString(),
        MediaId = title,
        Choice = new FormatChoice.Video(720),
        DownloadFolder = Target,
    };

    public long Add(string title, Platform platform = Platform.YouTube) => Queue.Add(new[] { Item(title, platform) }).Single();

    public DownloadStatus Status(long id) => Queue.Find(id)!.Status;

    public Task UntilAsync(long id, DownloadStatus status) => FakeTools.UntilAsync(() => Queue.Find(id)?.Status == status);

    public Task IdleAsync() => FakeTools.UntilAsync(() => Queue.IsIdle);
}
