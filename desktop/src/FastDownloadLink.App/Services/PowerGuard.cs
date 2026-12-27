using System;
using System.Runtime.InteropServices;
using Microsoft.Win32;

namespace FastDownloadLink.App.Services;

/// <summary>Keeps the computer awake during downloads; the screen may still turn off. UI thread only.</summary>
public sealed class PowerGuard : IDisposable
{
    private const uint Continuous = 0x80000000;
    private const uint SystemRequired = 0x1;

    private readonly Action _resumed;
    private bool _active;

    /// <param name="resumed">Called on a background thread after the computer woke up.</param>
    public PowerGuard(Action resumed)
    {
        _resumed = resumed;
        SystemEvents.PowerModeChanged += OnPowerModeChanged;
    }

    /// <summary>Windows ties the request to the calling thread, so it must always be the same one.</summary>
    public void KeepAwake(bool active)
    {
        if (active == _active) return;
        _active = active;
        SetThreadExecutionState(active ? Continuous | SystemRequired : Continuous);
    }

    public void Dispose()
    {
        SystemEvents.PowerModeChanged -= OnPowerModeChanged;
        KeepAwake(false);
    }

    private void OnPowerModeChanged(object sender, PowerModeChangedEventArgs e)
    {
        if (e.Mode == PowerModes.Resume) _resumed();
    }

    [DllImport("kernel32.dll")]
    private static extern uint SetThreadExecutionState(uint flags);
}
