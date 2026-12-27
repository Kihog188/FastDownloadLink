using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using FastDownloadLink.Core.Model;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;

namespace FastDownloadLink.Core.Storage;

/// <summary>Queue and history as one document.</summary>
internal sealed class DownloadDocument
{
    public const int CurrentVersion = 1;

    [JsonProperty("schemaVersion")] public int SchemaVersion { get; set; } = CurrentVersion;

    [JsonProperty("nextId")] public long NextId { get; set; } = 1;

    [JsonProperty("items")] public List<DownloadItem> Items { get; set; } = new();

    /// <summary>Download folders that no item uses any more but that can still hold partial files.</summary>
    [JsonProperty("leftoverFolders")] public List<string> LeftoverFolders { get; set; } = new();

    /// <summary>
    /// False when something of the saved list is not in here, so partial files without an item can still be needed.
    /// </summary>
    [JsonIgnore] public bool IsComplete { get; set; } = true;
}

/// <summary>Writes the queue to disk. Changes within a short time become one write.</summary>
public sealed class DownloadStore : IDisposable
{
    /// <summary>Longer than any scan or backup of a small file takes.</summary>
    private static readonly TimeSpan LoadWait = TimeSpan.FromSeconds(30);

    private readonly object _writing = new();
    private readonly AtomicJsonFile<JObject> _file;
    private readonly TimeSpan _delay;
    private readonly TimeSpan _loadWait;
    private readonly Timer _timer;
    private Func<DownloadDocument>? _source;
    private int _pending;

    public DownloadStore(string path)
        : this(path, TimeSpan.FromMilliseconds(500))
    {
    }

    /// <param name="loadWait">How long to wait for a file that another program holds; 30 seconds when null.</param>
    internal DownloadStore(string path, TimeSpan delay, TimeSpan? loadWait = null)
    {
        _loadWait = loadWait ?? LoadWait;
        _file = new AtomicJsonFile<JObject>(path);
        _delay = delay;
        _timer = new Timer(_ => Flush());
    }

    /// <summary>
    /// The saved list is there but could not be opened. Nothing is written then: the list on disk stays as it is for the
    /// next start.
    /// </summary>
    internal bool IsLocked { get; private set; }

    /// <summary>Can block for a long time when another program holds the file.</summary>
    /// <param name="source">Gives the current content for every later write; called on any thread.</param>
    /// <param name="use">
    /// Takes over the saved content. Nothing is written before it has returned, so a list that is not complete yet never
    /// replaces the saved one.
    /// </param>
    internal DownloadDocument Load(Func<DownloadDocument> source, Action<DownloadDocument>? use = null)
    {
        if (!_file.TryLoad(_loadWait, out var json, out var isIntact, IsKnown))
        {
            IsLocked = true;
            var empty = new DownloadDocument { IsComplete = false };
            use?.Invoke(empty);
            return empty;
        }

        var document = new DownloadDocument { IsComplete = isIntact };
        if (json != null)
        {
            var serializer = JsonSerializer.Create(AtomicJsonFile<JObject>.Settings);
            // Read one by one, so that a damaged entry does not take the others with it.
            foreach (var entry in (JArray)json["items"]!)
            {
                try
                {
                    if (entry.ToObject<DownloadItem>(serializer) is { Id: > 0 } item) document.Items.Add(item);
                    else document.IsComplete = false;
                }
                catch (Exception e) when (e is JsonException or FormatException or ArgumentException or OverflowException)
                {
                    document.IsComplete = false;
                }
            }

            document.NextId = Math.Max(1, (long?)json["nextId"] ?? 1);
            if (json["leftoverFolders"] is JArray folders)
            {
                document.LeftoverFolders.AddRange(folders.Where(folder => folder.Type == JTokenType.String).Select(folder => (string)folder!));
            }

            foreach (var item in document.Items) document.NextId = Math.Max(document.NextId, item.Id + 1);
        }

        use?.Invoke(document);
        _source = source;
        return document;
    }

    /// <summary>Writes soon.</summary>
    internal void Schedule()
    {
        if (Interlocked.Exchange(ref _pending, 1) == 0) _timer.Change(_delay, Timeout.InfiniteTimeSpan);
    }

    /// <summary>Writes what is waiting now.</summary>
    internal void Flush()
    {
        lock (_writing)
        {
            if (Interlocked.Exchange(ref _pending, 0) == 0 || _source == null) return;
            try
            {
                _file.Save(JObject.FromObject(_source(), JsonSerializer.Create(AtomicJsonFile<JObject>.Settings)));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Usually a full disk. Written with the next change; the downloads themselves are not affected.
                Interlocked.Exchange(ref _pending, 0);
            }
        }
    }

    public void Dispose()
    {
        _timer.Dispose();
        Flush();
    }

    private static bool IsKnown(JObject json) =>
        json["items"] is JArray
        // A number that does not fit into a long has another type of value.
        && json["schemaVersion"] is JValue { Value: long version }
        && version == DownloadDocument.CurrentVersion
        && json["nextId"] is null or JValue { Value: long };
}
