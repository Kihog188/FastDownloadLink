using System;
using FastDownloadLink.App.Controls;
using FastDownloadLink.App.Mvvm;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.Text;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.App.ViewModels;

/// <summary>One item in the lists of downloads. The instance stays the same until the item changes to the other list.</summary>
public sealed class DownloadRowViewModel : ObservableObject
{
    private DownloadProgress? _progress;
    private bool _updating;
    private bool _updated;
    private string? _dateGroup;

    internal DownloadRowViewModel(DownloadItem item) => Item = item;

    public string Title => Item.Title;

    public string? ThumbnailUrl => Item.ThumbnailUrl;

    /// <summary>"ZIP", "RAR"… or null.</summary>
    public string? ArchiveType => Item.ArchiveType;

    /// <summary>"YouTube · 720p", with the size for a completed item.</summary>
    public string Details => ModelText.Join(ModelText.Separator, PlatformName, Quality, SizeText);

    /// <summary>"62% · 2.4 MB/s · 0:18 left" while downloading, or the error. Null in all other states.</summary>
    public string? StatusText
    {
        get
        {
            if (Item.Status == DownloadStatus.Failed) return ModelText.Error(Item.ErrorCode ?? ErrorCode.Unknown);
            if (Item.Status != DownloadStatus.Downloading || _progress == null) return null;
            var culture = AppResources.Culture;
            return ModelText.Join(
                ModelText.Separator,
                PercentText,
                _progress.BytesPerSecond is { } speed ? Formatters.Speed(speed, culture) : null,
                _progress.EtaSeconds is { } eta ? AppResources.Text("Eta", Formatters.Duration(eta)) : null);
        }
    }

    /// <summary>0 to 100.</summary>
    public double Progress => (_progress?.Fraction ?? 0) * 100;

    public DownloadRowState State => Item.Status switch
    {
        DownloadStatus.Queued => DownloadRowState.Waiting,
        DownloadStatus.Downloading => DownloadRowState.Downloading,
        DownloadStatus.Processing => DownloadRowState.Processing,
        DownloadStatus.Canceled => DownloadRowState.Cancelled,
        DownloadStatus.Interrupted => DownloadRowState.Interrupted,
        DownloadStatus.Completed => Item.FileMissing ? DownloadRowState.FileMissing : DownloadRowState.Completed,
        _ => FailedState,
    };

    /// <summary>"Today", "Yesterday" or a date; only for completed items.</summary>
    public string? DateGroup
    {
        get => _dateGroup;
        private set => Set(ref _dateGroup, value);
    }

    public string AccessibleName => ModelText.Join(", ", Title, PlatformName, Quality, SizeText, StateName, DateGroup);

    internal DownloadItem Item { get; private set; }

    internal bool IsDone => Item.Status == DownloadStatus.Completed;

    private string PlatformName => ModelText.Name(Item.Platform);

    private string Quality => ModelText.Name(Item.Choice);

    private string? SizeText => IsDone ? ModelText.Size(Item.FileSizeBytes) : null;

    private string? PercentText => _progress?.Fraction is { } fraction ? Formatters.Percent(fraction) + "%" : null;

    private DownloadRowState FailedState
    {
        get
        {
            var code = Item.ErrorCode ?? ErrorCode.Unknown;
            if (!code.IsRetryable()) return DownloadRowState.FailedFinal;
            if (code != ErrorCode.ExtractorError || _updated) return DownloadRowState.Failed;
            return _updating ? DownloadRowState.FailedUpdating : DownloadRowState.FailedNeedsUpdate;
        }
    }

    private string? StateName => State switch
    {
        DownloadRowState.Waiting => AppResources.Text("StatusWaiting"),
        DownloadRowState.Downloading => ModelText.Join(", ", AppResources.Text("StatusDownloading"), PercentText),
        DownloadRowState.Processing => AppResources.Text("StatusProcessing"),
        DownloadRowState.Interrupted => AppResources.Text("StatusInterrupted"),
        DownloadRowState.Cancelled => AppResources.Text("StatusCancelled"),
        DownloadRowState.FileMissing => AppResources.Text("FileMissing"),
        DownloadRowState.Completed => null,
        _ => StatusText,
    };

    internal void Update(DownloadItem item, DownloadProgress? progress)
    {
        // Another failure can again be a reason to update.
        if (item.Status != DownloadStatus.Failed) _updated = false;
        Item = item;
        _progress = progress;
        Raise("");
    }

    internal void UpdateProgress(DownloadProgress? progress)
    {
        _progress = progress;
        Raise(nameof(StatusText));
        Raise(nameof(Progress));
        Raise(nameof(AccessibleName));
    }

    internal void SetEngineState(bool updating, bool succeeded)
    {
        if (Item.ErrorCode != ErrorCode.ExtractorError) return;
        _updating = updating;
        _updated |= succeeded;
        Raise(nameof(State));
        Raise(nameof(AccessibleName));
    }

    internal void Refresh(DateTime today)
    {
        DateGroup = Item.CompletedAt is { } completed && IsDone ? GroupOf(completed.LocalDateTime.Date, today) : null;
        Raise("");
    }

    private static string GroupOf(DateTime date, DateTime today)
    {
        if (date == today) return AppResources.Text("DateToday");
        return date == today.AddDays(-1) ? AppResources.Text("DateYesterday") : Formatters.Date(date, today, AppResources.Culture);
    }
}
