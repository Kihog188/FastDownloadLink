using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Core.Queue;

/// <summary>Questions about completed downloads and their files.</summary>
public sealed class DownloadLibrary
{
    private readonly DownloadQueue _queue;
    private readonly Func<string, Task<DeleteResult>> _delete;

    public DownloadLibrary(DownloadQueue queue)
        : this(queue, RecycleBin.DeleteAsync)
    {
    }

    internal DownloadLibrary(DownloadQueue queue, Func<string, Task<DeleteResult>> delete)
    {
        _queue = queue;
        _delete = delete;
    }

    /// <summary>
    /// Newest completed item with the same content and choice whose file is still there. The container does not matter.
    /// </summary>
    public DownloadItem? FindDuplicate(MediaInfo info, FormatChoice choice)
    {
        var item = Completed()
            .Where(candidate => candidate.ExtractorKey == info.ExtractorKey && candidate.MediaId == info.Id && candidate.Choice == choice)
            .OrderByDescending(candidate => candidate.CompletedAt)
            .FirstOrDefault(candidate => !IsMissing(candidate));
        return item;
    }

    /// <summary>Ids of the source with a completed download that is not known to be missing.</summary>
    public ISet<string> DownloadedIds(string extractorKey) => new HashSet<string>(
        Completed().Where(item => item.ExtractorKey == extractorKey && !item.FileMissing && item.MediaId != null).Select(item => item.MediaId!),
        StringComparer.Ordinal);

    /// <summary>Looks for the file of every completed item.</summary>
    public Task RefreshMissingAsync() => Task.Run(() =>
        _queue.SetFileMissing(Completed().Select(item => new KeyValuePair<long, bool>(item.Id, IsMissing(item))).ToList()));

    /// <summary>Looks for one file.</summary>
    /// <returns>True when it is there.</returns>
    public async Task<bool> CheckFileAsync(long id)
    {
        if (_queue.Find(id) is not { Status: DownloadStatus.Completed } item) return false;
        var missing = await Task.Run(() => IsMissing(item)).ConfigureAwait(false);
        _queue.SetFileMissing(new[] { new KeyValuePair<long, bool>(id, missing) });
        return !missing;
    }

    /// <summary>Removes an item, first moving its file to the recycle bin when asked to.</summary>
    /// <returns>InUse when the file could not be deleted; the item then stays.</returns>
    public async Task<DeleteResult> DeleteAsync(long id, bool withFile)
    {
        var path = _queue.Find(id)?.FilePath;
        if (withFile && path != null)
        {
            var result = await _delete(path).ConfigureAwait(false);
            if (result != DeleteResult.Deleted) return result;
        }

        await _queue.RemoveAsync(id).ConfigureAwait(false);
        return DeleteResult.Deleted;
    }

    private static bool IsMissing(DownloadItem item) => item.FilePath == null || !File.Exists(item.FilePath);

    private IEnumerable<DownloadItem> Completed() => _queue.Snapshot().Where(item => item.Status == DownloadStatus.Completed);
}
