using System;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Tools;

public enum YtDlpUpdateResult
{
    /// <summary>Not looked for: the last check is recent, or downloads are running.</summary>
    Skipped,
    UpToDate,
    Updated,
}

/// <summary>Keeps yt-dlp current, because sites change often and old versions stop working.</summary>
public sealed class YtDlpUpdater
{
    internal static readonly TimeSpan Interval = TimeSpan.FromDays(7);

    private readonly Toolchain _toolchain;
    private readonly Func<bool> _isIdle;
    private readonly Func<DateTimeOffset> _now;

    /// <param name="isIdle">True while no download is running.</param>
    public YtDlpUpdater(Toolchain toolchain, Func<bool> isIdle)
        : this(toolchain, isIdle, () => DateTimeOffset.UtcNow)
    {
    }

    internal YtDlpUpdater(Toolchain toolchain, Func<bool> isIdle, Func<DateTimeOffset> now)
    {
        _toolchain = toolchain;
        _isIdle = isIdle;
        _now = now;
    }

    /// <summary>Checks at most once a week.</summary>
    /// <exception cref="AppException">Failed; the installed version stays in use.</exception>
    public Task<YtDlpUpdateResult> UpdateIfDueAsync(CancellationToken cancellationToken) =>
        IsDue(_toolchain.YtDlpCheckedAt, _now()) ? UpdateAsync(null, cancellationToken) : Task.FromResult(YtDlpUpdateResult.Skipped);

    /// <summary>Checks now, unless a download is running.</summary>
    /// <exception cref="AppException">Failed; the installed version stays in use.</exception>
    public Task<YtDlpUpdateResult> UpdateAsync(CancellationToken cancellationToken) => UpdateAsync(null, cancellationToken);

    /// <param name="onNewVersion">Called on a background thread when a newer version is about to be downloaded.</param>
    /// <exception cref="AppException">Failed; the installed version stays in use.</exception>
    public async Task<YtDlpUpdateResult> UpdateAsync(Action? onNewVersion, CancellationToken cancellationToken)
    {
        if (!_isIdle()) return YtDlpUpdateResult.Skipped;
        var updated = await _toolchain.UpdateYtDlpAsync(_now(), onNewVersion, cancellationToken).ConfigureAwait(false);
        return updated ? YtDlpUpdateResult.Updated : YtDlpUpdateResult.UpToDate;
    }

    /// <summary>A check in the future means the clock was moved back.</summary>
    internal static bool IsDue(DateTimeOffset? lastCheck, DateTimeOffset now) =>
        lastCheck == null || lastCheck > now || now - lastCheck >= Interval;
}
