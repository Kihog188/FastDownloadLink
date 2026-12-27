using System.Collections.Generic;
using System.Linq;

namespace FastDownloadLink.Core.Model;

/// <summary>A file-host list reduced to its supported files.</summary>
public sealed class MediaList
{
    public MediaList(string id, string title, Platform platform, IReadOnlyList<MediaInfo> items)
    {
        Id = id;
        Title = title;
        Platform = platform;
        Items = items;
    }

    public string Id { get; }

    /// <summary>The list id when the source title is blank.</summary>
    public string Title { get; }

    public Platform Platform { get; }

    /// <summary>
    /// Downloadable video and audio files plus every archive, in source order. At least two items, at least one of
    /// them available.
    /// </summary>
    public IReadOnlyList<MediaInfo> Items { get; }

    public int AvailableCount => Items.Count(item => item.Available);

    public long TotalBytes => Items.Where(item => item.Available).Sum(item => item.FileSizeBytes ?? 0L);

    public string? ThumbnailUrl => Items.Select(item => item.ThumbnailUrl).FirstOrDefault(url => url != null);
}
