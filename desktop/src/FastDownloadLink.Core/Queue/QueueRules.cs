using System;
using System.Collections.Generic;
using System.Linq;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Queue;

/// <summary>
/// Pure decisions of the download queue. A Pixeldrain item that failed with <see cref="ErrorCode.RateLimited"/> is a
/// barrier: it holds back every queued Pixeldrain item until the user retries or removes it. Failures of a single
/// file (<see cref="ErrorCode.FileLocked"/> and all others) hold back nothing.
/// </summary>
public static class QueueRules
{
    public const int MaxRunning = 2;
    public const int MaxRunningPixeldrain = 2;

    /// <summary>The item to start now, or null when all slots are taken or nothing may run.</summary>
    /// <param name="maxPixeldrain">Lower than the default while the source accepts fewer connections.</param>
    /// <param name="canStart">False for an item that has to wait for something else; later items may pass it.</param>
    public static DownloadItem? NextToStart(
        IReadOnlyCollection<DownloadItem> items, int maxPixeldrain = MaxRunningPixeldrain, Func<DownloadItem, bool>? canStart = null)
    {
        if (items.Count(item => item.Status.IsRunning()) >= MaxRunning) return null;
        var pixeldrainFull = RunningPixeldrain(items) >= maxPixeldrain;
        return Runnable(items).FirstOrDefault(item => !(pixeldrainFull && IsPixeldrain(item)) && canStart?.Invoke(item) != false);
    }

    internal static int RunningPixeldrain(IEnumerable<DownloadItem> items) =>
        items.Count(item => item.Status.IsRunning() && IsPixeldrain(item));

    /// <summary>The oldest queued item that is not held back, whether or not a slot is free.</summary>
    public static DownloadItem? NextQueued(IReadOnlyCollection<DownloadItem> items) => Runnable(items).FirstOrDefault();

    /// <summary>Running items plus queued items that are not held back. Zero means the queue is idle.</summary>
    public static int RunnablePendingCount(IReadOnlyCollection<DownloadItem> items) =>
        items.Count(item => item.Status.IsRunning()) + Runnable(items).Count();

    /// <summary>True when a barrier other than <paramref name="excludingId"/> exists.</summary>
    public static bool HasRateLimitBarrier(IEnumerable<DownloadItem> items, long? excludingId = null) =>
        items.Any(item => IsRateLimitBarrier(item) && item.Id != excludingId);

    /// <summary>
    /// Items that go back to the queue when the user retries <paramref name="id"/>. Retrying a barrier lifts it, so
    /// every rate-limited Pixeldrain item is queued again; any other item only retries itself.
    /// </summary>
    public static IReadOnlyList<long> ItemsToRequeue(IReadOnlyCollection<DownloadItem> items, long id)
    {
        var item = items.FirstOrDefault(candidate => candidate.Id == id);
        if (item == null) return Array.Empty<long>();
        if (IsRateLimitBarrier(item)) return items.Where(IsRateLimitBarrier).Select(i => i.Id).OrderBy(i => i).ToList();
        return CanChange(item.Status, DownloadStatus.Queued) && !item.Status.IsRunning()
            ? new[] { id }
            : Array.Empty<long>();
    }

    /// <summary>
    /// Every status change is checked against the current status, so concurrent actions (cancel and completion, start
    /// and cancel) cannot overwrite each other.
    /// </summary>
    public static bool CanChange(DownloadStatus from, DownloadStatus to) => to switch
    {
        DownloadStatus.Downloading => from == DownloadStatus.Queued,
        DownloadStatus.Processing => from.IsRunning(),
        DownloadStatus.Completed or DownloadStatus.Failed or DownloadStatus.Interrupted => from.IsRunning(),
        DownloadStatus.Canceled => from.IsPending(),
        // Retry; a finished item whose file is gone; a source that only asked to wait for a free connection.
        DownloadStatus.Queued => from.CanRetry() || from == DownloadStatus.Completed || from == DownloadStatus.Downloading,
        _ => false,
    };

    private static IEnumerable<DownloadItem> Runnable(IReadOnlyCollection<DownloadItem> items)
    {
        var barrier = HasRateLimitBarrier(items);
        return items
            .Where(item => item.Status == DownloadStatus.Queued && !(barrier && IsPixeldrain(item)))
            .OrderBy(item => item.Id);
    }

    private static bool IsRateLimitBarrier(DownloadItem item) =>
        IsPixeldrain(item) && item.Status == DownloadStatus.Failed && item.ErrorCode == ErrorCode.RateLimited;

    private static bool IsPixeldrain(DownloadItem item) => item.Platform == Platform.Pixeldrain;
}
