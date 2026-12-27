using System;
using System.Collections.Generic;
using System.IO;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Storage;

/// <summary>User settings, written on every change.</summary>
public sealed class SettingsStore
{
    /// <summary>For the constructor, which runs before there is a window.</summary>
    private static readonly TimeSpan FirstWait = TimeSpan.FromMilliseconds(200);

    private static readonly TimeSpan LongWait = TimeSpan.FromSeconds(30);

    private readonly object _gate = new();
    private readonly AtomicJsonFile<AppSettings> _file;

    /// <summary>Changes made before the file could be read; they are applied to its content later.</summary>
    private readonly List<Action<AppSettings>> _waiting = new();

    private AppSettings _settings = new();
    private bool _isLoaded;

    /// <summary>Uses default values when another program holds the file; see <see cref="LoadAsync"/>.</summary>
    public SettingsStore(string path)
    {
        _file = new AtomicJsonFile<AppSettings>(path);
        TryLoad(FirstWait);
    }

    /// <summary>
    /// False while the saved settings could not be opened. Changes are then only kept in memory, so that the file is not
    /// replaced by default values.
    /// </summary>
    public bool IsLoaded
    {
        get
        {
            lock (_gate) return _isLoaded;
        }
    }

    /// <summary>A copy; changes to it have no effect.</summary>
    public AppSettings Current
    {
        get
        {
            lock (_gate) return _settings.Clone();
        }
    }

    /// <summary>The chosen or the default folder.</summary>
    public string DownloadFolder => Current.DownloadFolder ?? AppPaths.DefaultDownloadFolder();

    /// <summary>Waits in the background for a file that was held by another program.</summary>
    /// <returns><see cref="IsLoaded"/>.</returns>
    public Task<bool> LoadAsync() => LoadAsync(LongWait);

    internal Task<bool> LoadAsync(TimeSpan wait) => Task.Run(() => IsLoaded || TryLoad(wait));

    /// <returns>False when the change could not be written; it is still used until the app is closed.</returns>
    public bool Update(Action<AppSettings> change)
    {
        lock (_gate)
        {
            change(_settings);
            if (_isLoaded) return Save();
            _waiting.Add(change);
            return false;
        }
    }

    private bool TryLoad(TimeSpan wait)
    {
        // Outside of the lock: the UI thread reads settings meanwhile.
        if (!_file.TryLoad(wait, out var saved, out _)) return false;
        lock (_gate)
        {
            _settings = saved ?? new AppSettings();
            _isLoaded = true;
            if (_waiting.Count == 0) return true;
            _waiting.ForEach(change => change(_settings));
            _waiting.Clear();
            Save();
            return true;
        }
    }

    private bool Save()
    {
        try
        {
            _file.Save(_settings);
            return true;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return false;
        }
    }
}
