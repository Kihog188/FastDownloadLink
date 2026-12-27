using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows.Input;
using FastDownloadLink.App.Mvvm;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.Text;
using FastDownloadLink.Core.Formats;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.App.ViewModels;

/// <summary>What the home page shows below the link.</summary>
public abstract class HomeResult : ObservableObject
{
    /// <summary>Texts are made when they are read, so it is enough to have all of them read again.</summary>
    internal virtual void OnLanguageChanged() => Raise("");
}

public sealed class IdleResult : HomeResult
{
}

public sealed class LoadingResult : HomeResult
{
}

/// <summary>One quality in the preview.</summary>
public sealed class FormatOptionViewModel : ObservableObject
{
    private readonly FormatOption _option;

    internal FormatOptionViewModel(FormatOption option) => _option = option;

    public string Label => ModelText.Name(_option.Choice);

    /// <summary>Empty when unknown.</summary>
    public string SizeText => ModelText.Size(_option.EstimatedBytes);

    public string AccessibleName => ModelText.Join(", ", Label, SizeText);

    internal FormatChoice Choice => _option.Choice;

    internal long? EstimatedBytes => _option.EstimatedBytes;

    internal void Refresh() => Raise("");
}

public sealed class SingleResult : HomeResult
{
    private readonly Action _selectionChanged;
    private FormatOptionViewModel _selected;

    internal SingleResult(MediaInfo info, FormatChoice? lastChoice, Action selectionChanged)
    {
        Info = info;
        _selectionChanged = selectionChanged;
        var options = FormatOptionsBuilder.Build(info, lastChoice);
        VideoOptions = options.Video.Select(option => new FormatOptionViewModel(option)).ToList();
        AudioOptions = options.Audio.Select(option => new FormatOptionViewModel(option)).ToList();
        FileOption = options.File == null ? null : new FormatOptionViewModel(options.File);
        _selected = All.First(option => option.Choice == options.Preselected);
    }

    public string? ThumbnailUrl => Info.ThumbnailUrl;

    /// <summary>"ZIP", "RAR"… or null.</summary>
    public string? ArchiveType => Info.ArchiveType;

    public string Title => Info.Title;

    /// <summary>Uploader and duration, or the size of a file.</summary>
    public string Meta => Info.Platform == Platform.Pixeldrain
        ? ModelText.Size(Info.FileSizeBytes)
        : ModelText.Join(ModelText.Separator, Info.Uploader, Info.DurationSeconds is { } seconds ? Formatters.Duration(seconds) : null);

    public IReadOnlyList<FormatOptionViewModel> VideoOptions { get; }

    public IReadOnlyList<FormatOptionViewModel> AudioOptions { get; }

    /// <summary>The only option of an archive.</summary>
    public FormatOptionViewModel? FileOption { get; }

    /// <summary>One of the options above, never null.</summary>
    public FormatOptionViewModel SelectedOption
    {
        get => _selected;
        set
        {
            // A binding can write null while it is being removed.
            if (value != null && Set(ref _selected, value)) _selectionChanged();
        }
    }

    internal MediaInfo Info { get; }

    private IEnumerable<FormatOptionViewModel> All =>
        VideoOptions.Concat(AudioOptions).Concat(FileOption == null ? Array.Empty<FormatOptionViewModel>() : new[] { FileOption });

    internal override void OnLanguageChanged()
    {
        base.OnLanguageChanged();
        foreach (var option in All) option.Refresh();
    }
}

/// <summary>One file of a list.</summary>
public sealed class FileItemViewModel : ObservableObject
{
    private readonly Action _checkedChanged;
    private readonly bool _downloaded;
    private bool _isChecked;

    internal FileItemViewModel(MediaInfo info, bool downloaded, Action checkedChanged)
    {
        Info = info;
        _downloaded = downloaded;
        _checkedChanged = checkedChanged;
    }

    public string Name => Info.Title;

    public string SizeText => ModelText.Size(Info.FileSizeBytes);

    /// <summary>"Downloaded", "Unavailable" or null.</summary>
    public string? StatusText =>
        !CanSelect ? AppResources.Text("FileUnavailable") : _downloaded ? AppResources.Text("FileDownloaded") : null;

    /// <summary>The name is then shown completely, because it ends with the number of the part.</summary>
    public bool IsArchive => Info.Kind == ContentKind.Archive;

    public bool CanSelect => Info.Available;

    public bool IsChecked
    {
        get => _isChecked;
        set
        {
            if (value && !CanSelect) return;
            if (Set(ref _isChecked, value)) _checkedChanged();
        }
    }

    public string AccessibleName => ModelText.Join(", ", Name, SizeText, StatusText);

    internal MediaInfo Info { get; }

    /// <summary>Without reporting it to the list.</summary>
    internal void Check(bool value) => Set(ref _isChecked, value && CanSelect, nameof(IsChecked));

    internal void Refresh() => Raise("");
}

public sealed class ListResult : HomeResult
{
    private readonly MediaList _list;
    private readonly Action _selectionChanged;
    private readonly int _total;
    private int _checked;

    internal ListResult(MediaList list, ISet<string> downloadedIds, Action selectionChanged)
    {
        _list = list;
        _selectionChanged = selectionChanged;
        _total = list.AvailableCount;
        Items = list.Items.Select(info => new FileItemViewModel(info, downloadedIds.Contains(info.Id), OnItemChanged)).ToList();
        ToggleAllCommand = new Command(ToggleAll);
    }

    public string Title => _list.Title;

    /// <summary>"7 files · 5.3 GB" of what can be downloaded.</summary>
    public string Meta => ModelText.Join(
        ModelText.Separator, AppResources.Text(_total == 1 ? "FileCountOne" : "FileCountOther", _total), ModelText.Size(_list.TotalBytes));

    /// <summary>"3/7".</summary>
    public string CountText => _checked + "/" + _total;

    /// <summary>Null when only some files are checked. Changed through <see cref="ToggleAllCommand"/>.</summary>
    public bool? AllChecked => _checked == 0 ? false : _checked == _total ? true : null;

    /// <summary>Checks everything, or nothing when everything is checked.</summary>
    public ICommand ToggleAllCommand { get; }

    public string SelectAllAccessibleName => AppResources.Text("NarSelectAll", _checked, _total);

    public IReadOnlyList<FileItemViewModel> Items { get; }

    internal bool HasSelection => _checked > 0;

    internal IReadOnlyList<MediaInfo> Selection => Items.Where(item => item.IsChecked).Select(item => item.Info).ToList();

    internal override void OnLanguageChanged()
    {
        base.OnLanguageChanged();
        foreach (var item in Items) item.Refresh();
    }

    private void ToggleAll()
    {
        var check = _checked < _total;
        foreach (var item in Items) item.Check(check);
        OnItemChanged();
    }

    private void OnItemChanged()
    {
        _checked = Items.Count(item => item.IsChecked);
        Raise(nameof(CountText));
        Raise(nameof(AllChecked));
        Raise(nameof(SelectAllAccessibleName));
        _selectionChanged();
    }
}

public sealed class ErrorResult : HomeResult
{
    private readonly Func<ErrorResult, IReadOnlyList<ActionItem>> _actions;

    internal ErrorResult(ErrorCode code, Func<ErrorResult, IReadOnlyList<ActionItem>> actions)
    {
        Code = code;
        _actions = actions;
        Actions = actions(this);
    }

    public string Message => ModelText.Error(Code);

    /// <summary>In the order they are shown; can be empty.</summary>
    public IReadOnlyList<ActionItem> Actions { get; private set; }

    internal ErrorCode Code { get; }

    internal void RefreshActions()
    {
        Actions = _actions(this);
        Raise(nameof(Actions));
    }

    internal override void OnLanguageChanged()
    {
        Actions = _actions(this);
        base.OnLanguageChanged();
    }
}
