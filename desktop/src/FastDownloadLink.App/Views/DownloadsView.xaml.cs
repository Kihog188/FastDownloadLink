using System;
using System.Collections.Specialized;
using System.ComponentModel;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Data;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using FastDownloadLink.App.Controls;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.ViewModels;

namespace FastDownloadLink.App.Views;

public partial class DownloadsView : UserControl
{
    private DownloadsViewModel? _downloads;
    private INotifyCollectionChanged? _active;
    private INotifyCollectionChanged? _done;

    /// <summary>The list that had the keyboard last, until it moves to something else.</summary>
    private ListBox? _focusedList;

    public DownloadsView()
    {
        InitializeComponent();
        DataContextChanged += OnDataContextChanged;
        Tabs.SelectionChanged += OnTabChanged;
        AddHandler(Keyboard.GotKeyboardFocusEvent, new KeyboardFocusChangedEventHandler(OnFocusMoved), handledEventsToo: true);
        AddHandler(Keyboard.LostKeyboardFocusEvent, new KeyboardFocusChangedEventHandler(OnFocusLeft), handledEventsToo: true);
        // The names of the days change one row at a time, which can leave the groups out of order.
        AppResources.LanguageChanged += (_, _) =>
            Dispatcher.BeginInvoke(DispatcherPriority.Background, new Action(() => (DoneList.ItemsSource as ICollectionView)?.Refresh()));
    }

    private void OnDataContextChanged(object sender, DependencyPropertyChangedEventArgs e)
    {
        if (_downloads != null) _downloads.PropertyChanged -= OnDownloadsChanged;
        _downloads = e.NewValue as DownloadsViewModel;
        if (_downloads == null) return;
        _downloads.PropertyChanged += OnDownloadsChanged;
        ShowTab();
        WatchActive();
        ShowDone();
    }

    private void OnDownloadsChanged(object? sender, PropertyChangedEventArgs e)
    {
        switch (e.PropertyName)
        {
            case nameof(DownloadsViewModel.SelectedTab):
                ShowTab();
                break;
            case nameof(DownloadsViewModel.Active):
                WatchActive();
                break;
            case nameof(DownloadsViewModel.Done):
                ShowDone();
                break;
        }
    }

    private void ShowTab()
    {
        var done = _downloads!.SelectedTab == DownloadsTab.Done;
        Tabs.SelectedIndex = done ? 1 : 0;
        ActivePanel.Visibility = done ? Visibility.Collapsed : Visibility.Visible;
        DonePanel.Visibility = done ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OnTabChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_downloads != null && Tabs.SelectedIndex >= 0) _downloads.SelectedTab = (DownloadsTab)Tabs.SelectedIndex;
    }

    private void WatchActive()
    {
        if (_active != null) _active.CollectionChanged -= OnActiveChanged;
        _active = _downloads!.Active;
        if (_active != null) _active.CollectionChanged += OnActiveChanged;
    }

    private void ShowDone()
    {
        if (_done != null) _done.CollectionChanged -= OnDoneChanged;
        var rows = _downloads!.Done;
        _done = rows;
        if (rows == null)
        {
            DoneList.ItemsSource = null;
            return;
        }

        rows.CollectionChanged += OnDoneChanged;
        var view = new ListCollectionView(rows) { IsLiveGrouping = true };
        view.LiveGroupingProperties.Add(nameof(DownloadRowViewModel.DateGroup));
        view.GroupDescriptions.Add(new PropertyGroupDescription(nameof(DownloadRowViewModel.DateGroup)));
        DoneList.ItemsSource = view;
    }

    private void OnActiveChanged(object? sender, NotifyCollectionChangedEventArgs e) => KeepFocus(ActiveList, e);

    private void OnDoneChanged(object? sender, NotifyCollectionChangedEventArgs e) => KeepFocus(DoneList, e);

    private void OnFocusMoved(object sender, KeyboardFocusChangedEventArgs e)
    {
        _focusedList = ActiveList.IsKeyboardFocusWithin ? ActiveList : DoneList.IsKeyboardFocusWithin ? DoneList : null;
    }

    private void OnFocusLeft(object sender, KeyboardFocusChangedEventArgs e)
    {
        // Moving to another window, or to nothing because the element is gone, does not count.
        if (e.NewFocus is DependencyObject next and not Window && ReferenceEquals(Window.GetWindow(next), Window.GetWindow(this))
            && next is Visual visual && !IsAncestorOf(visual))
        {
            _focusedList = null;
        }
    }

    /// <summary>A row that had the keyboard has left: the next one takes it over, or the previous one, or the tab.</summary>
    private void KeepFocus(ListBox list, NotifyCollectionChangedEventArgs e)
    {
        if (e.Action != NotifyCollectionChangedAction.Remove || !ReferenceEquals(_focusedList, list)) return;
        var index = e.OldStartingIndex;
        Dispatcher.BeginInvoke(DispatcherPriority.Background, new Action(() =>
        {
            if (!list.IsVisible || Window.GetWindow(this) is not { IsActive: true } window) return;
            var focused = Keyboard.FocusedElement;
            // The list itself takes the focus when the focused row is removed; that is not a place to stay at.
            if (focused is UIElement { IsVisible: true } element && !ReferenceEquals(element, window)
                && !ReferenceEquals(element, list) && PresentationSource.FromVisual(element) != null)
            {
                return;
            }

            if (list.Items.Count == 0)
            {
                Focus((Selector)Tabs, Tabs.SelectedIndex);
                return;
            }

            var next = Math.Min(index, list.Items.Count - 1);
            list.SelectedIndex = next;
            list.ScrollIntoView(list.Items[next]);
            list.UpdateLayout();
            if (list.ItemContainerGenerator.ContainerFromItem(list.Items[next]) is ListBoxItem row) row.Focus();
        }));
    }

    private static void Focus(Selector list, int index)
    {
        if (list.ItemContainerGenerator.ContainerFromIndex(index) is ListBoxItem item) item.Focus();
    }

    private static DownloadRow? RowOf(object item) => VisualTree.Descendants<DownloadRow>((DependencyObject)item).FirstOrDefault();

    private static bool IsOnButton(object source) =>
        source is DependencyObject element && VisualTree.Ancestor<ButtonBase>(element is Visual ? element : null) != null;

    private void OnRowDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (e.ChangedButton == MouseButton.Left && !IsOnButton(e.OriginalSource)) RowOf(sender)?.Activate();
    }

    private void OnRowRightClick(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;
        RowOf(sender)?.OpenMenu(atPointer: true);
    }

    // The menu key opens on release: an open menu closes itself when it sees that release.
    private void OnRowKeyUp(object sender, KeyEventArgs e)
    {
        if (e.Key != Key.Apps) return;
        e.Handled = true;
        RowOf(sender)?.OpenMenu(atPointer: false);
    }

    private void OnRowKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.System && e.SystemKey == Key.F10 && Keyboard.Modifiers == ModifierKeys.Shift)
        {
            e.Handled = true;
            RowOf(sender)?.OpenMenu(atPointer: false);
        }
        else if (e.Key == Key.Enter && !e.IsRepeat && ReferenceEquals(e.OriginalSource, sender))
        {
            e.Handled = true;
            RowOf(sender)?.Activate();
        }
    }
}
