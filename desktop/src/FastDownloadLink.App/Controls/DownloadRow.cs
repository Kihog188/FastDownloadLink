using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Threading;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// One row of the downloads lists, made for a ListBoxItem with the DownloadListItem style. Every command receives
/// <see cref="CommandParameter"/>.
/// </summary>
[TemplatePart(Name = MoreButtonPart, Type = typeof(Button))]
public sealed class DownloadRow : Control
{
    public static readonly DependencyProperty StateProperty = DependencyProperty.Register(
        nameof(State), typeof(DownloadRowState), typeof(DownloadRow), new PropertyMetadata(DownloadRowState.Waiting, OnStateChanged));

    /// <summary>0 to 100, used while downloading.</summary>
    public static readonly DependencyProperty ProgressProperty = Register<double>(nameof(Progress));

    /// <summary>Wraps to two lines; an archive name is always shown completely.</summary>
    public static readonly DependencyProperty TitleProperty = Register<string>(nameof(Title));

    /// <summary>"TikTok · 1080p" or "TikTok · 1080p · 24.6 MB". Not shown for a missing file.</summary>
    public static readonly DependencyProperty DetailsProperty = Register<string>(nameof(Details));

    /// <summary>Shown after Details while downloading ("62% · 2.4 MB/s · 0:18 left") and for a failure. Other states have a fixed text.</summary>
    public static readonly DependencyProperty StatusTextProperty = Register<string>(nameof(StatusText));

    public static readonly DependencyProperty ThumbnailUrlProperty = Register<string>(nameof(ThumbnailUrl));

    /// <summary>"ZIP", "RAR"… for an archive, otherwise null.</summary>
    public static readonly DependencyProperty ArchiveTypeProperty = Register<string>(nameof(ArchiveType));

    public static readonly DependencyProperty OpenCommandProperty = Register<ICommand>(nameof(OpenCommand));

    public static readonly DependencyProperty ShowInFolderCommandProperty = Register<ICommand>(nameof(ShowInFolderCommand));

    public static readonly DependencyProperty CopyLinkCommandProperty = Register<ICommand>(nameof(CopyLinkCommand));

    /// <summary>Menu of a completed row; expected to ask first.</summary>
    public static readonly DependencyProperty DeleteCommandProperty = Register<ICommand>(nameof(DeleteCommand));

    /// <summary>Completed row whose file is missing.</summary>
    public static readonly DependencyProperty DownloadAgainCommandProperty = Register<ICommand>(nameof(DownloadAgainCommand));

    /// <summary>Failed, interrupted and cancelled rows.</summary>
    public static readonly DependencyProperty RetryCommandProperty = Register<ICommand>(nameof(RetryCommand));

    public static readonly DependencyProperty UpdateCommandProperty = Register<ICommand>(nameof(UpdateCommand));

    /// <summary>The close button of a waiting or running row.</summary>
    public static readonly DependencyProperty CancelCommandProperty = Register<ICommand>(nameof(CancelCommand));

    /// <summary>The close button of a stopped row, and "remove from history" of a missing file.</summary>
    public static readonly DependencyProperty RemoveCommandProperty = Register<ICommand>(nameof(RemoveCommand));

    public static readonly DependencyProperty CommandParameterProperty = Register<object>(nameof(CommandParameter));

    private const string MoreButtonPart = "PART_More";

    private Button? moreButton;

    static DownloadRow()
    {
        FocusableProperty.OverrideMetadata(typeof(DownloadRow), new FrameworkPropertyMetadata(false));
    }

    public DownloadRowState State
    {
        get => (DownloadRowState)GetValue(StateProperty);
        set => SetValue(StateProperty, value);
    }

    public double Progress
    {
        get => (double)GetValue(ProgressProperty);
        set => SetValue(ProgressProperty, value);
    }

    public string? Title
    {
        get => (string?)GetValue(TitleProperty);
        set => SetValue(TitleProperty, value);
    }

    public string? Details
    {
        get => (string?)GetValue(DetailsProperty);
        set => SetValue(DetailsProperty, value);
    }

    public string? StatusText
    {
        get => (string?)GetValue(StatusTextProperty);
        set => SetValue(StatusTextProperty, value);
    }

    public string? ThumbnailUrl
    {
        get => (string?)GetValue(ThumbnailUrlProperty);
        set => SetValue(ThumbnailUrlProperty, value);
    }

    public string? ArchiveType
    {
        get => (string?)GetValue(ArchiveTypeProperty);
        set => SetValue(ArchiveTypeProperty, value);
    }

    public ICommand? OpenCommand
    {
        get => (ICommand?)GetValue(OpenCommandProperty);
        set => SetValue(OpenCommandProperty, value);
    }

    public ICommand? ShowInFolderCommand
    {
        get => (ICommand?)GetValue(ShowInFolderCommandProperty);
        set => SetValue(ShowInFolderCommandProperty, value);
    }

    public ICommand? CopyLinkCommand
    {
        get => (ICommand?)GetValue(CopyLinkCommandProperty);
        set => SetValue(CopyLinkCommandProperty, value);
    }

    public ICommand? DeleteCommand
    {
        get => (ICommand?)GetValue(DeleteCommandProperty);
        set => SetValue(DeleteCommandProperty, value);
    }

    public ICommand? DownloadAgainCommand
    {
        get => (ICommand?)GetValue(DownloadAgainCommandProperty);
        set => SetValue(DownloadAgainCommandProperty, value);
    }

    public ICommand? RetryCommand
    {
        get => (ICommand?)GetValue(RetryCommandProperty);
        set => SetValue(RetryCommandProperty, value);
    }

    public ICommand? UpdateCommand
    {
        get => (ICommand?)GetValue(UpdateCommandProperty);
        set => SetValue(UpdateCommandProperty, value);
    }

    public ICommand? CancelCommand
    {
        get => (ICommand?)GetValue(CancelCommandProperty);
        set => SetValue(CancelCommandProperty, value);
    }

    public ICommand? RemoveCommand
    {
        get => (ICommand?)GetValue(RemoveCommandProperty);
        set => SetValue(RemoveCommandProperty, value);
    }

    public object? CommandParameter
    {
        get => (object?)GetValue(CommandParameterProperty);
        set => SetValue(CommandParameterProperty, value);
    }

    public override void OnApplyTemplate()
    {
        base.OnApplyTemplate();
        if (moreButton is not null) moreButton.Click -= OnMoreClick;
        moreButton = GetTemplateChild(MoreButtonPart) as Button;
        if (moreButton is not null) moreButton.Click += OnMoreClick;
    }

    /// <summary>Double click or Enter: opens the file, or the menu when the file is gone.</summary>
    public void Activate()
    {
        if (State == DownloadRowState.Completed)
        {
            if (OpenCommand?.CanExecute(CommandParameter) == true) OpenCommand.Execute(CommandParameter);
        }
        else if (State == DownloadRowState.FileMissing)
        {
            OpenMenu(atPointer: false);
        }
    }

    /// <summary>The menu of a completed row; other rows have none. Opens under the menu button or at the pointer.</summary>
    public void OpenMenu(bool atPointer)
    {
        var missing = State == DownloadRowState.FileMissing;
        if ((!missing && State != DownloadRowState.Completed) || moreButton is null) return;
        Container?.SetCurrentValue(ListBoxItem.IsSelectedProperty, true);

        var menu = new ContextMenu { PlacementTarget = moreButton };
        if (missing)
        {
            Add(menu, "ActionDownloadAgain", DownloadAgainCommand);
        }
        else
        {
            Add(menu, "ActionOpen", OpenCommand);
        }

        Add(menu, "ActionShowInFolder", ShowInFolderCommand);
        Add(menu, "MenuCopyLink", CopyLinkCommand);
        if (missing)
        {
            Add(menu, "RemoveFromHistory", RemoveCommand);
        }
        else
        {
            Add(menu, "MenuDelete", DeleteCommand);
        }

        if (atPointer)
        {
            menu.Placement = PlacementMode.MousePoint;
        }
        else
        {
            menu.Placement = PlacementMode.Custom;
            menu.CustomPopupPlacementCallback = AlignRight;
        }

        menu.IsOpen = true;
    }

    private static CustomPopupPlacement[] AlignRight(Size popup, Size target, Point offset) => new[]
    {
        new CustomPopupPlacement(new Point(target.Width - popup.Width, target.Height), PopupPrimaryAxis.Vertical),
        new CustomPopupPlacement(new Point(target.Width - popup.Width, -popup.Height), PopupPrimaryAxis.Vertical),
    };

    private static DependencyProperty Register<T>(string name) =>
        DependencyProperty.Register(name, typeof(T), typeof(DownloadRow));

    private static void OnStateChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        var row = (DownloadRow)d;
        if (!row.IsKeyboardFocusWithin) return;

        // The focused button may disappear with the old state; keep the keyboard in the list then.
        row.Dispatcher.BeginInvoke(DispatcherPriority.Input, new Action(() =>
        {
            if (row.IsVisible && Keyboard.FocusedElement is null or Window) row.Container?.Focus();
        }));
    }

    private ListBoxItem? Container => VisualTree.Ancestor<ListBoxItem>(this);

    private void Add(ContextMenu menu, string textKey, ICommand? command)
    {
        var item = new MenuItem { CommandParameter = CommandParameter, Command = command };
        item.SetResourceReference(HeaderedItemsControl.HeaderProperty, textKey);
        menu.Items.Add(item);
    }

    private void OnMoreClick(object sender, RoutedEventArgs e) => OpenMenu(atPointer: false);
}
