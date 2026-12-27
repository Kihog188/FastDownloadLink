using System;
using System.Collections.Generic;

namespace FastDownloadLink.Core.Engine;

/// <summary>Average speed of the last seconds.</summary>
internal sealed class SpeedMeter
{
    private static readonly TimeSpan Window = TimeSpan.FromSeconds(5);

    private readonly Queue<(TimeSpan Time, long Bytes)> _samples = new();

    /// <summary>Adds the total received so far and returns bytes per second, or null when it is not known yet.</summary>
    public long? Add(TimeSpan time, long bytes)
    {
        _samples.Enqueue((time, bytes));
        while (_samples.Count > 2 && time - _samples.Peek().Time > Window) _samples.Dequeue();
        var first = _samples.Peek();
        var seconds = (time - first.Time).TotalSeconds;
        return seconds >= 0.1 ? (long)((bytes - first.Bytes) / seconds) : null;
    }
}
