using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.Core.Queue;

/// <summary>
/// Runs the downloads and owns every item, finished ones included. All state is behind one lock; readers get copies.
/// Whoever stops an item decides its status first and then ends the work, so a late result cannot change it back.
/// </summary>
public sealed class DownloadQueue : IDisposable
{
    /// <summary>The partial files of a failed item are deleted after this time.</summary>
    internal static readonly TimeSpan KeepFailed = TimeSpan.FromDays(7);

    /// <summary>After waking up, the network has this long to come back before a download fails.</summary>
    private static readonly TimeSpan ResumeWindow = TimeSpan.FromMinutes(1);

    private readonly object _gate = new();
    private readonly List<DownloadItem> _items = new();
    private readonly Dictionary<long, Job> _jobs = new();
    private readonly Dictionary<long, DownloadProgress> _progress = new();

    /// <summary>Folders that items have left because they were not usable; cleaned when they are back.</summary>
    private readonly HashSet<string> _leftoverFolders = new(StringComparer.OrdinalIgnoreCase);
    private readonly ManualResetEventSlim _loaded = new();
    private readonly DownloadStore _store;
    private readonly IItemDownloader _downloader;
    private readonly FileSaver _saver;
    private readonly ErrorLog _log;
    private readonly string _dataRoot;
    private readonly Func<string> _currentFolder;
    private readonly Func<DateTimeOffset> _now;
    private readonly TimeSpan _wakeCheck;
    private readonly TimeSpan _wakeRetry;
    private readonly Func<string, Task> _delete;
    private readonly Func<string, Func<string, bool>, Task<bool>> _sweep;
    private Stopwatch? _sinceResume;
    private long _nextId = 1;
    private int _pixeldrainLimit = QueueRules.MaxRunningPixeldrain;
    private bool _started;
    private bool _stopping;

    /// <param name="dataRoot">Data folder of the app.</param>
    /// <param name="currentFolder">Download folder of the settings.</param>
    public DownloadQueue(
        DownloadStore store, IItemDownloader downloader, FileSaver saver, ErrorLog log, string dataRoot, Func<string> currentFolder)
        : this(store, downloader, saver, log, dataRoot, currentFolder, () => DateTimeOffset.UtcNow, TimeSpan.FromSeconds(1.5), TimeSpan.FromSeconds(5))
    {
    }

    /// <param name="wakeCheck">Time for the notice about waking up to arrive after a connection error.</param>
    /// <param name="wakeRetry">Pause between attempts after waking up.</param>
    /// <param name="delete">Deletes a working directory.</param>
    /// <param name="sweep">Deletes the working directories in a download folder that are not in use.</param>
    internal DownloadQueue(
        DownloadStore store,
        IItemDownloader downloader,
        FileSaver saver,
        ErrorLog log,
        string dataRoot,
        Func<string> currentFolder,
        Func<DateTimeOffset> now,
        TimeSpan wakeCheck,
        TimeSpan wakeRetry,
        Func<string, Task>? delete = null,
        Func<string, Func<string, bool>, Task<bool>>? sweep = null)
    {
        _store = store;
        _downloader = downloader;
        _saver = saver;
        _log = log;
        _dataRoot = dataRoot;
        _currentFolder = currentFolder;
        _now = now;
        _wakeCheck = wakeCheck;
        _wakeRetry = wakeRetry;
        _delete = delete ?? (directory => WorkDirectory.DeleteAsync(directory));
        _sweep = sweep ?? ((folder, isUsed) => WorkDirectory.SweepAsync(folder, dataRoot, isUsed));
    }

    /// <summary>
    /// An item was added, changed or removed. Raised on any thread and possibly late: read the item with
    /// <see cref="Find"/>, which gives null when it is gone.
    /// </summary>
    public event Action<long>? Changed;

    /// <summary>New progress of a running item, see <see cref="ProgressOf"/>. Raised on a background thread.</summary>
    public event Action<long>? ProgressChanged;

    /// <summary>The last running item has completed or failed and nothing else has started.</summary>
    public event Action? AllEnded;

    /// <summary>Items that are downloading or processing.</summary>
    public int RunningCount
    {
        get
        {
            lock (_gate) return _items.Count(item => item.Status.IsRunning());
        }
    }

    /// <summary>True when no work is going on, not even cleaning up after an item.</summary>
    public bool IsIdle
    {
        get
        {
            lock (_gate) return _jobs.Count == 0;
        }
    }

    /// <summary>
    /// The saved items could not be opened. The list starts empty, and nothing is saved until the next start of the app.
    /// </summary>
    public bool IsLocked => _store.IsLocked;

    /// <summary>Ends when the folders have been looked through for files that nobody needs.</summary>
    internal Task Sweeping { get; private set; } = Task.CompletedTask;

    /// <summary>
    /// Reads the saved items. What was running when the app ended is then interrupted. Nothing starts before
    /// <see cref="Start"/>.
    /// </summary>
    public async Task LoadAsync()
    {
        await Task.Run(() =>
        {
            var document = _store.Load(CreateDocument, Use);
            _loaded.Set();
            if (IsLocked) _log.Append(ErrorCode.Unknown, "The list of downloads is held by another program");
            _store.Schedule();
            // Partial files that seem to belong to nobody may belong to an item that is missing here.
            if (!document.IsComplete) return;
            // Not waited for: a folder can be on a drive that is away, which can take long to find out.
            var folders = document.Items.Select(item => item.DownloadFolder).Append(_currentFolder()).Concat(document.LeftoverFolders);
            Sweeping = Task.Run(() => SweepAsync(folders.Distinct(StringComparer.OrdinalIgnoreCase).ToList()));
        }).ConfigureAwait(false);
    }

    private void Use(DownloadDocument document)
    {
        lock (_gate)
        {
            _nextId = Math.Max(_nextId, document.NextId);
            _items.InsertRange(0, document.Items.OrderBy(item => item.Id));
            foreach (var item in _items.Where(item => item.Status.IsRunning()))
            {
                item.Status = DownloadStatus.Interrupted;
                item.StoppedAt = _now();
            }

            foreach (var item in _items.Where(item => !WorkDirectory.IsName(item.WorkName)))
            {
                item.WorkName = WorkDirectory.NewName(_dataRoot);
                document.IsComplete = false; // Its partial files cannot be found any more.
            }

            _leftoverFolders.UnionWith(document.LeftoverFolders);
        }
    }

    private async Task SweepAsync(IEnumerable<string> folders)
    {
        foreach (var folder in folders.Where(folder => !string.IsNullOrEmpty(folder)))
        {
            if (!await _sweep(folder, IsUsed).ConfigureAwait(false)) continue;
            bool removed;
            lock (_gate) removed = _leftoverFolders.Remove(folder);
            if (removed) _store.Schedule();
        }
    }

    /// <summary>Whether an item still needs its working directory.</summary>
    private bool IsUsed(string workName)
    {
        lock (_gate)
        {
            return _items.Exists(item => string.Equals(item.WorkName, workName, StringComparison.OrdinalIgnoreCase) && KeepsPartialFiles(item));
        }
    }

    /// <summary>Lets waiting items run.</summary>
    public void Start()
    {
        lock (_gate) _started = true;
        Pump();
    }

    /// <summary>Call when something an item may be waiting for has changed.</summary>
    public void Pump()
    {
        List<(DownloadItem Item, Job Job)> started;
        lock (_gate) started = TakeNext();
        Launch(started);
    }

    /// <summary>Marks what may start now as running. Inside the lock.</summary>
    private List<(DownloadItem Item, Job Job)> TakeNext()
    {
        var started = new List<(DownloadItem Item, Job Job)>();
        while (_started && !_stopping && _jobs.Count < QueueRules.MaxRunning)
        {
            // A cancelled item can be queued again while its processes are still ending.
            var next = QueueRules.NextToStart(_items, _pixeldrainLimit, item => !_jobs.ContainsKey(item.Id) && _downloader.CanStart(item));
            if (next == null) break;
            next.Status = DownloadStatus.Downloading;
            next.StartedAt = _now();
            var job = new Job();
            _jobs.Add(next.Id, job);
            started.Add((next.Clone(), job));
        }

        return started;
    }

    private void Launch(List<(DownloadItem Item, Job Job)> started)
    {
        foreach (var (item, job) in started)
        {
            Notify(item.Id);
            _ = Task.Run(() => RunAsync(item, job));
        }
    }

    /// <summary>All items by id.</summary>
    public IReadOnlyList<DownloadItem> Snapshot()
    {
        lock (_gate) return _items.Select(item => item.Clone()).ToList();
    }

    public DownloadItem? Find(long id)
    {
        lock (_gate) return Get(id)?.Clone();
    }

    /// <summary>Progress of a running item, or null.</summary>
    public DownloadProgress? ProgressOf(long id)
    {
        lock (_gate) return _progress.TryGetValue(id, out var progress) ? progress : null;
    }

    /// <summary>Adds items in the given order, after the saved ones have been read.</summary>
    /// <returns>Their ids.</returns>
    public IReadOnlyList<long> Add(IEnumerable<DownloadItem> items)
    {
        _loaded.Wait();
        var ids = new List<long>();
        lock (_gate)
        {
            foreach (var item in items.Select(item => item.Clone()))
            {
                item.Id = _nextId++;
                item.Status = DownloadStatus.Queued;
                item.CreatedAt = _now();
                item.WorkName = WorkDirectory.NewName(_dataRoot);
                _items.Add(item);
                ids.Add(item.Id);
            }
        }

        ids.ForEach(Notify);
        Pump();
        return ids;
    }

    /// <summary>Stops a waiting or running item and deletes its partial files.</summary>
    public async Task CancelAsync(long id)
    {
        DownloadItem copy;
        Job? job;
        lock (_gate)
        {
            var item = Get(id);
            if (item == null || !QueueRules.CanChange(item.Status, DownloadStatus.Canceled)) return;
            // The file is being put in place at this moment; the item completes. A waiting item can still have the job of
            // its last download, which is only cleaning up.
            if (_jobs.TryGetValue(id, out job) && job.Saving && item.Status.IsRunning()) return;
            item.Status = DownloadStatus.Canceled;
            item.StoppedAt = _now();
            item.DownloadedBytes = null;
            _progress.Remove(id);
            copy = item.Clone();
        }

        Notify(id);
        if (job == null)
        {
            await CleanWithoutJobAsync(copy).ConfigureAwait(false);
        }
        else
        {
            // Ends processes and closes connections before it returns, which is too slow for the caller's thread.
            await Task.Run(job.Cancel).ConfigureAwait(false);
            await job.Ended.Task.ConfigureAwait(false);
        }

        Pump();
    }

    /// <summary>
    /// Queues a stopped item again, or a completed one whose file is gone. Continues the partial files, except after a
    /// cancellation or when they are too old.
    /// </summary>
    public async Task RetryAsync(long id)
    {
        List<DownloadItem> candidates;
        lock (_gate)
        {
            var ids = QueueRules.ItemsToRequeue(_items, id);
            candidates = _items.Where(item => ids.Contains(item.Id)).Select(item => item.Clone()).ToList();
        }

        // Looking at a folder can take long, so not inside the lock.
        var folder = _currentFolder();
        var usable = await Task.Run(() => candidates
            .Select(item => item.DownloadFolder)
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToDictionary(path => path, FolderAccess.IsWritable, StringComparer.OrdinalIgnoreCase)).ConfigureAwait(false);

        var abandoned = new List<DownloadItem>();
        lock (_gate)
        {
            foreach (var candidate in candidates)
            {
                var item = Get(candidate.Id);
                if (item == null || item.Status != candidate.Status) continue;
                var moves = !usable[candidate.DownloadFolder] && !string.Equals(item.DownloadFolder, folder, StringComparison.OrdinalIgnoreCase);
                if (moves || !KeepsPartialFiles(item))
                {
                    // Never the folder of before: it may be in the middle of being deleted, and what is left in it belongs
                    // to nobody then.
                    if (moves) _leftoverFolders.Add(item.DownloadFolder);
                    else if (!_jobs.ContainsKey(item.Id)) abandoned.Add(item.Clone());
                    if (moves) item.DownloadFolder = folder;
                    item.WorkName = WorkDirectory.NewName(_dataRoot);
                    item.DownloadedBytes = null;
                }

                item.Status = DownloadStatus.Queued;
                item.ErrorCode = null;
                item.StoppedAt = null;
                item.CompletedAt = null;
                item.FilePath = null;
                item.FileSizeBytes = null;
                item.FileMissing = false;
            }
        }

        _ = Task.Run(() => Task.WhenAll(abandoned.Select(DeletePartialFilesAsync)));
        candidates.ForEach(item => Notify(item.Id));
        Pump();
    }

    /// <summary>Removes a stopped or completed item from the list and deletes its partial files. Saved files stay.</summary>
    public async Task RemoveAsync(long id)
    {
        DownloadItem item;
        bool ending;
        lock (_gate)
        {
            var found = Get(id);
            if (found == null || found.Status.IsPending()) return;
            item = found;
            _items.Remove(found);
            ending = _jobs.ContainsKey(id); // Cleans up by itself.
        }

        Notify(id);
        // Before the files are deleted: a removed limit lets other items run.
        Pump();
        if (!ending && item.Status != DownloadStatus.Completed) await CleanWithoutJobAsync(item).ConfigureAwait(false);
    }

    /// <summary>Records whether the files of completed items are still there.</summary>
    public void SetFileMissing(IEnumerable<KeyValuePair<long, bool>> missing)
    {
        var changed = new List<long>();
        lock (_gate)
        {
            foreach (var entry in missing)
            {
                var item = Get(entry.Key);
                if (item is not { Status: DownloadStatus.Completed }) continue;
                // Looked at before another item took over the path.
                var isMissing = entry.Value || item.FilePath == null;
                if (item.FileMissing == isMissing) continue;
                item.FileMissing = isMissing;
                changed.Add(item.Id);
            }
        }

        changed.ForEach(Notify);
    }

    /// <summary>The computer woke up: connections are gone and the network may need a moment.</summary>
    public void NotifyResumed()
    {
        lock (_gate) _sinceResume = Stopwatch.StartNew();
    }

    /// <summary>
    /// Interrupts everything that runs, keeps the partial files and saves the list. Nothing starts afterwards.
    /// </summary>
    /// <returns>False when something was still running after <paramref name="timeout"/>.</returns>
    public async Task<bool> StopAsync(TimeSpan timeout)
    {
        var interrupted = new List<long>();
        List<Job> jobs;
        lock (_gate)
        {
            _stopping = true;
            foreach (var item in _items)
            {
                if (!item.Status.IsRunning() || !_jobs.TryGetValue(item.Id, out var job) || job.Saving) continue;
                item.Status = DownloadStatus.Interrupted;
                item.StoppedAt = _now();
                interrupted.Add(item.Id);
            }

            jobs = _jobs.Values.ToList();
        }

        _store.Schedule();
        _store.Flush(); // First, in case Windows ends the app before the processes are gone.
        await Task.Run(() => jobs.ForEach(job => job.Cancel())).ConfigureAwait(false);
        interrupted.ForEach(Notify);
        var all = Task.WhenAll(jobs.Select(job => job.Ended.Task));
        var ended = all == await Task.WhenAny(all, Task.Delay(timeout)).ConfigureAwait(false);
        _store.Flush();
        return ended;
    }

    public void Dispose() => _store.Dispose();

    private async Task RunAsync(DownloadItem item, Job job)
    {
        var directory = "";
        var ended = false;
        try
        {
            directory = PathFor(item);
            CreateWorkDirectory(directory);
            var file = await DownloadAsync(item, directory, job).ConfigureAwait(false);
            lock (_gate)
            {
                job.Token.ThrowIfCancellationRequested();
                if (Get(item.Id)?.Status.IsRunning() != true) throw new OperationCanceledException();
                job.Saving = true;
            }

            var saved = Save(item, file);
            Complete(item.Id, saved);
            _store.Flush();
            ended = true;
            await CleanAsync(item).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (job.Token.IsCancellationRequested)
        {
            // The status was set by whoever cancelled.
        }
        catch (Exception e)
        {
            ended = Fail(item, directory, job, e);
        }

        bool clean;
        lock (_gate)
        {
            _progress.Remove(item.Id);
            var current = Get(item.Id);
            // Another folder: the item was cancelled and queued again.
            clean = current is null or { Status: DownloadStatus.Canceled } || current.WorkName != item.WorkName;
        }

        // While the job still counts, so that a new attempt cannot start in a folder that is being deleted.
        if (clean) await CleanAsync(item).ConfigureAwait(false);
        List<(DownloadItem Item, Job Job)> started;
        lock (_gate)
        {
            _jobs.Remove(item.Id);
            // A free connection may let more than one item run again.
            if (item.Platform == Platform.Pixeldrain && !job.Busy) _pixeldrainLimit = QueueRules.MaxRunningPixeldrain;
            // In the same step, so nobody sees an idle queue between two items.
            started = TakeNext();
            ended &= _jobs.Count == 0 && !_stopping;
        }

        job.Ended.TrySetResult(true);
        Notify(item.Id);
        Launch(started);
        if (ended) AllEnded?.Invoke();
        job.Dispose();
    }

    private async Task<string> DownloadAsync(DownloadItem item, string directory, Job job)
    {
        while (true)
        {
            try
            {
                return await _downloader
                    .DownloadAsync(item, directory, progress => OnProgress(item.Id, progress), () => OnProcessing(item.Id), job.Token)
                    .ConfigureAwait(false);
            }
            catch (AppException e) when (e.Code is ErrorCode.Network or ErrorCode.Timeout && !job.Token.IsCancellationRequested)
            {
                // The error can arrive before the notice that the computer woke up.
                await Task.Delay(_wakeCheck, job.Token).ConfigureAwait(false);
                lock (_gate)
                {
                    var resumed = _sinceResume != null && _sinceResume.Elapsed < ResumeWindow;
                    if (!resumed || Get(item.Id)?.Status != DownloadStatus.Downloading) throw;
                }

                await Task.Delay(_wakeRetry, job.Token).ConfigureAwait(false);
            }
        }
    }

    private static string PathFor(DownloadItem item)
    {
        try
        {
            return WorkDirectory.PathFor(item.DownloadFolder, item.WorkName);
        }
        catch (Exception e) when (e is ArgumentException or NotSupportedException)
        {
            throw FolderFailure(e);
        }
    }

    private static void CreateWorkDirectory(string directory)
    {
        try
        {
            WorkDirectory.Create(directory);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException or NotSupportedException)
        {
            throw FolderFailure(e);
        }
    }

    private string Save(DownloadItem item, string file)
    {
        try
        {
            return _saver.Save(item, file);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException or NotSupportedException)
        {
            throw FolderFailure(e);
        }
    }

    /// <summary>Whatever keeps the folder from being used, except a full disk, has the same meaning for the user.</summary>
    private static AppException FolderFailure(Exception e)
    {
        var known = FileErrors.ToAppException(e);
        return known.Code == ErrorCode.NoSpace ? known : new AppException(ErrorCode.StoragePermissionDenied, known.Detail, e);
    }

    private void Complete(long id, string path)
    {
        var replaced = new List<long>();
        long? size = null;
        try
        {
            size = new FileInfo(path).Length;
        }
        catch (IOException)
        {
            // Moved away already.
        }

        lock (_gate)
        {
            var item = Get(id);
            if (item == null || !QueueRules.CanChange(item.Status, DownloadStatus.Completed)) return;
            item.Status = DownloadStatus.Completed;
            item.ErrorCode = null;
            item.FilePath = path;
            item.FileSizeBytes = size;
            item.CompletedAt = _now();
            // An older file with this name was deleted outside of the app. Its item must not claim the new file.
            foreach (var other in _items)
            {
                if (other == item || !string.Equals(other.FilePath, path, StringComparison.OrdinalIgnoreCase)) continue;
                other.FilePath = null;
                other.FileMissing = true;
                replaced.Add(other.Id);
            }
        }

        replaced.ForEach(Notify);
        Notify(id);
    }

    /// <returns>True when the item has failed, false when it waits again or was stopped by the user.</returns>
    private bool Fail(DownloadItem item, string directory, Job job, Exception exception)
    {
        var error = exception as AppException ?? (exception is IOException or UnauthorizedAccessException
            ? FileErrors.ToAppException(exception)
            : new AppException(ErrorCode.Unknown, exception.GetType().Name + ": " + exception.Message, exception));
        var code = Refine(error.Code, directory);
        lock (_gate)
        {
            var current = Get(item.Id);
            if (current == null || !current.Status.IsRunning()) return false;
            if (current.Status == DownloadStatus.Downloading && WaitsAgain(error, job))
            {
                current.Status = DownloadStatus.Queued;
                return false;
            }

            current.Status = DownloadStatus.Failed;
            current.ErrorCode = code;
            current.StoppedAt = _now();
        }

        _log.Append(code, error.Detail, item.Platform);
        return true;
    }

    private bool WaitsAgain(AppException error, Job job)
    {
        if (ToolsUnavailableException.IsCauseOf(error)) return true;
        if (error.InnerException is not PixeldrainBusyException) return false;
        // Waits until one of the others ends. Without another one there is nothing to wait for, and trying again by
        // the clock is not wanted: the item then fails like with any other limit.
        var others = QueueRules.RunningPixeldrain(_items) - 1;
        if (others < 1) return false;
        _pixeldrainLimit = others;
        job.Busy = true;
        return true;
    }

    /// <summary>Programs report a full disk or a removed drive in many ways; the disk itself tells it reliably.</summary>
    private static ErrorCode Refine(ErrorCode code, string directory)
    {
        if (code is not (ErrorCode.Unknown or ErrorCode.PostprocessError or ErrorCode.StoragePermissionDenied)) return code;
        if (!Directory.Exists(directory)) return ErrorCode.StoragePermissionDenied;
        return DiskSpace.FreeBytes(directory) < DiskSpace.FullBytes ? ErrorCode.NoSpace : code;
    }

    private void OnProgress(long id, DownloadProgress progress)
    {
        lock (_gate)
        {
            var item = Get(id);
            if (item?.Status != DownloadStatus.Downloading) return;
            _progress[id] = progress;
            item.DownloadedBytes = progress.DownloadedBytes ?? item.DownloadedBytes;
            item.TotalBytes = progress.TotalBytes ?? item.TotalBytes;
        }

        ProgressChanged?.Invoke(id);
    }

    private void OnProcessing(long id)
    {
        lock (_gate)
        {
            var item = Get(id);
            if (item == null || !QueueRules.CanChange(item.Status, DownloadStatus.Processing)) return;
            item.Status = DownloadStatus.Processing;
            _progress.Remove(id);
        }

        Notify(id);
    }

    /// <summary>Deletes everything that only an unfinished item needs.</summary>
    private async Task CleanAsync(DownloadItem item)
    {
        await DeletePartialFilesAsync(item).ConfigureAwait(false);
        _downloader.Forget(item);
    }

    /// <summary>
    /// The same for the caller's thread, which must not wait for a slow drive. A new attempt can start before the files are
    /// gone. It uses another folder, but the same information about the link, so that is removed first.
    /// </summary>
    private Task CleanWithoutJobAsync(DownloadItem item)
    {
        _downloader.Forget(item);
        return Task.Run(() => DeletePartialFilesAsync(item));
    }

    private async Task DeletePartialFilesAsync(DownloadItem item)
    {
        try
        {
            await _delete(PathFor(item)).ConfigureAwait(false);
            WorkDirectory.DeleteEmptyRoot(item.DownloadFolder);
        }
        catch (AppException)
        {
            // A folder that cannot exist has nothing to clean.
        }
    }

    private bool KeepsPartialFiles(DownloadItem item) => item.Status switch
    {
        DownloadStatus.Failed => item.StoppedAt == null || _now() - item.StoppedAt < KeepFailed,
        DownloadStatus.Canceled or DownloadStatus.Completed => false,
        _ => true,
    };

    private DownloadItem? Get(long id) => _items.Find(item => item.Id == id);

    private void Notify(long id)
    {
        _store.Schedule();
        Changed?.Invoke(id);
    }

    private DownloadDocument CreateDocument()
    {
        lock (_gate) return new DownloadDocument { NextId = _nextId, Items = _items.Select(item => item.Clone()).ToList(), LeftoverFolders = _leftoverFolders.ToList() };
    }

    private sealed class Job : IDisposable
    {
        private readonly CancellationTokenSource _source = new();

        public Job() => Token = _source.Token;

        public CancellationToken Token { get; }

        public TaskCompletionSource<bool> Ended { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);

        /// <summary>Too late to stop.</summary>
        public bool Saving { get; set; }

        /// <summary>Went back to the queue because the source accepts no further connection.</summary>
        public bool Busy { get; set; }

        public void Cancel()
        {
            try
            {
                _source.Cancel();
            }
            catch (Exception e) when (e is ObjectDisposedException or AggregateException)
            {
                // Ended in the meantime.
            }
        }

        public void Dispose() => _source.Dispose();
    }
}
