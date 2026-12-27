using System;
using System.Collections.Generic;
using System.Linq;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Core.Queue;

public enum EnqueueStatus
{
    Added,

    /// <summary>The same content and choice was downloaded before and the file is still there. Nothing was added.</summary>
    AlreadyDownloaded,

    /// <summary>Nothing was added.</summary>
    NotEnoughSpace,
}

public sealed class EnqueueResult
{
    internal EnqueueResult(EnqueueStatus status, DownloadItem? existing = null)
    {
        Status = status;
        Existing = existing;
    }

    public EnqueueStatus Status { get; }

    /// <summary>The earlier download, only for <see cref="EnqueueStatus.AlreadyDownloaded"/>.</summary>
    public DownloadItem? Existing { get; }
}

/// <summary>Turns previews into queue items.</summary>
public sealed class EnqueueService
{
    /// <summary>Always left free.</summary>
    internal const long SpareBytes = 200L * 1000 * 1000;

    private readonly DownloadQueue _queue;
    private readonly DownloadLibrary _library;
    private readonly SettingsStore _settings;
    private readonly Func<string, long?> _freeBytes;

    public EnqueueService(DownloadQueue queue, DownloadLibrary library, SettingsStore settings)
        : this(queue, library, settings, DiskSpace.FreeBytes)
    {
    }

    /// <param name="freeBytes">Free space for a folder, null when unknown.</param>
    internal EnqueueService(DownloadQueue queue, DownloadLibrary library, SettingsStore settings, Func<string, long?> freeBytes)
    {
        _queue = queue;
        _library = library;
        _settings = settings;
        _freeBytes = freeBytes;
    }

    /// <param name="estimatedBytes">Size shown for the choice, null when unknown.</param>
    /// <param name="force">Download again without asking.</param>
    public EnqueueResult Add(MediaInfo info, LinkParseResult.Valid link, FormatChoice choice, long? estimatedBytes, bool force)
    {
        if (!force && _library.FindDuplicate(info, choice) is { } existing) return new EnqueueResult(EnqueueStatus.AlreadyDownloaded, existing);
        if (!HasRoom(RequiredBytes(info, choice, estimatedBytes))) return new EnqueueResult(EnqueueStatus.NotEnoughSpace);
        // Archives have no choice worth remembering.
        if (info.Kind == ContentKind.Media) _settings.Update(settings => settings.LastChoice = choice);
        var item = Item(info, choice, info.CanonicalUrl ?? link.SourceUrl, info.EngineUrl ?? link.NormalizedUrl);
        item.TotalBytes = estimatedBytes;
        _queue.Add(new[] { item });
        return new EnqueueResult(EnqueueStatus.Added);
    }

    /// <summary>
    /// Adds the chosen files of a list as they are, in the given order. Files downloaded before are downloaded again,
    /// and the remembered choice does not change.
    /// </summary>
    public EnqueueResult AddFiles(IReadOnlyList<MediaInfo> files)
    {
        if (!HasRoom(files.Sum(file => file.FileSizeBytes ?? 0))) return new EnqueueResult(EnqueueStatus.NotEnoughSpace);
        _queue.Add(files.Select(file =>
        {
            var item = Item(file, FormatChoice.Original, file.CanonicalUrl ?? file.WebpageUrl, file.EngineUrl ?? file.WebpageUrl);
            item.TotalBytes = file.FileSizeBytes;
            return item;
        }));
        return new EnqueueResult(EnqueueStatus.Added);
    }

    /// <summary>
    /// A file that is kept as it is needs its size once, because saving is a rename. Merging, repackaging and extracting
    /// hold the source and the result at the same time.
    /// </summary>
    internal static long? RequiredBytes(MediaInfo info, FormatChoice choice, long? estimatedBytes)
    {
        if (choice == FormatChoice.Original) return estimatedBytes ?? info.FileSizeBytes;
        // Sound of a plain file: all of the file has to be downloaded.
        var size = info.DirectFile ? info.FileSizeBytes ?? estimatedBytes : estimatedBytes;
        return size * 2;
    }

    private bool HasRoom(long? required) =>
        required is null or 0 || _freeBytes(_settings.DownloadFolder) is not { } free || free >= required + SpareBytes;

    private DownloadItem Item(MediaInfo info, FormatChoice choice, string sourceUrl, string engineUrl)
    {
        var settings = _settings.Current;
        return new DownloadItem
        {
            SourceUrl = sourceUrl,
            EngineUrl = engineUrl,
            Platform = info.Platform,
            ExtractorKey = info.ExtractorKey,
            MediaId = info.Id,
            Title = info.Title,
            Uploader = info.Uploader,
            ThumbnailUrl = info.ThumbnailUrl,
            DurationSeconds = info.DurationSeconds,
            Choice = choice,
            VideoContainer = settings.VideoContainer,
            ArchiveType = info.ArchiveType,
            DirectFile = info.DirectFile,
            FileName = info.FileName,
            SourceSizeBytes = info.FileSizeBytes,
            DownloadFolder = _settings.DownloadFolder,
        };
    }
}
