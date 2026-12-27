using System;
using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using FastDownloadLink.App.Controls;
using FastDownloadLink.App.ViewModels;

namespace FastDownloadLink.App.Views;

public partial class HomeView : UserControl
{
    private HomeViewModel? _home;

    public HomeView()
    {
        InitializeComponent();
        DataContextChanged += OnDataContextChanged;
        // Pasting from the menu of the box works like the key: a link replaces the text and is read at once.
        CommandManager.AddPreviewExecutedHandler(LinkBox, OnPreviewExecuted);
    }

    /// <summary>Puts the caret at the end of the link box.</summary>
    public void FocusInput() => Dispatcher.BeginInvoke(DispatcherPriority.Input, new Action(() =>
    {
        if (!LinkBox.IsVisible) return;
        LinkBox.Focus();
        LinkBox.CaretIndex = LinkBox.Text.Length;
    }));

    /// <summary>Keys that work wherever the focus is on the page. The window passes them on.</summary>
    public void HandleKey(KeyEventArgs e)
    {
        if (_home == null) return;
        if (e.Key == Key.V && Keyboard.Modifiers == ModifierKeys.Control)
        {
            if (e.IsRepeat || !_home.TryPasteLink()) return;
            e.Handled = true;
            FocusInput();
        }
        else if (e.Key == Key.Escape && _home.Result is LoadingResult)
        {
            _home.CancelAnalysisCommand.Execute();
            e.Handled = true;
        }
        else if (e.Key == Key.Enter && Keyboard.Modifiers == ModifierKeys.None)
        {
            if (ReferenceEquals(e.OriginalSource, LinkBox))
            {
                _home.SubmitCommand.Execute();
                e.Handled = true;
            }
            // The window passes on keys from outside the page too, for example from the navigation bar.
            else if (e.OriginalSource is RadioButton or ListBoxItem { DataContext: FileItemViewModel })
            {
                _home.DownloadCommand.Execute();
                e.Handled = true;
            }
        }
    }

    private void OnDataContextChanged(object sender, DependencyPropertyChangedEventArgs e)
    {
        if (_home != null) _home.PropertyChanged -= OnHomeChanged;
        _home = e.NewValue as HomeViewModel;
        if (_home == null) return;
        _home.PropertyChanged += OnHomeChanged;
        Update();
    }

    private void OnHomeChanged(object? sender, PropertyChangedEventArgs e)
    {
        Update();
        if (e.PropertyName != nameof(HomeViewModel.Result)) return;

        // The focused button can disappear with the old result; the box is where typing continues.
        Dispatcher.BeginInvoke(DispatcherPriority.Background, new Action(() =>
        {
            if (IsVisible && Window.GetWindow(this) is { IsActive: true } window
                && (Keyboard.FocusedElement is null || ReferenceEquals(Keyboard.FocusedElement, window)))
            {
                FocusInput();
            }
        }));
    }

    private void Update()
    {
        DownloadRowArea.Visibility = _home!.Result is SingleResult or ListResult ? Visibility.Visible : Visibility.Collapsed;
        NoSpaceText.Visibility = _home.NoSpace ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OnReturnToInput(object sender, RoutedEventArgs e) => FocusInput();

    private void OnPreviewExecuted(object sender, ExecutedRoutedEventArgs e)
    {
        if (e.Command == ApplicationCommands.Paste && _home?.TryPasteLink() == true)
        {
            e.Handled = true;
            FocusInput();
        }
    }

    private void OnFileClick(object sender, MouseButtonEventArgs e) => Toggle(sender);

    private void OnFileKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key != Key.Space) return;
        e.Handled = true;
        if (!e.IsRepeat) Toggle(sender);
    }

    private static void Toggle(object row)
    {
        var item = (ListBoxItem)row;
        if (item.DataContext is FileItemViewModel file && ItemsControl.ItemsControlFromItemContainer(item) is CheckList list) list.Toggle(file);
    }
}
