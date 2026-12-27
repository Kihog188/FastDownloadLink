using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// Makes the selected row the only tab stop of a list, followed by the buttons inside it. WPF skips elements that are
/// not tab stops for the arrow keys too, so all rows are opened while such a key is handled, and also while the selected
/// row does not exist: nothing is selected yet, or it was scrolled away.
/// </summary>
public static class ListNavigation
{
    public static readonly DependencyProperty IsEnabledProperty = DependencyProperty.RegisterAttached(
        "IsEnabled", typeof(bool), typeof(ListNavigation), new PropertyMetadata(false, OnIsEnabledChanged));

    private static readonly DependencyPropertyKey OpensAllRowsPropertyKey = DependencyProperty.RegisterAttachedReadOnly(
        "OpensAllRows", typeof(bool), typeof(ListNavigation), new PropertyMetadata(true));

    /// <summary>Read by the row style.</summary>
    public static readonly DependencyProperty OpensAllRowsProperty = OpensAllRowsPropertyKey.DependencyProperty;

    public static bool GetIsEnabled(DependencyObject element) => (bool)element.GetValue(IsEnabledProperty);

    public static void SetIsEnabled(DependencyObject element, bool value) => element.SetValue(IsEnabledProperty, value);

    public static bool GetOpensAllRows(DependencyObject element) => (bool)element.GetValue(OpensAllRowsProperty);

    private static void OnIsEnabledChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is not ListBox list || !(bool)e.NewValue) return;
        list.PreviewKeyDown += OnPreviewKeyDown;
        list.AddHandler(UIElement.KeyDownEvent, new KeyEventHandler((_, _) => Update(list)), handledEventsToo: true);
        list.AddHandler(ScrollViewer.ScrollChangedEvent, new ScrollChangedEventHandler((_, _) => Update(list)));
        list.SelectionChanged += (_, _) => Update(list);
        list.GotKeyboardFocus += OnGotKeyboardFocus;
        list.Loaded += (_, _) => Update(list);
    }

    private static void OnPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key is Key.Up or Key.Down or Key.Left or Key.Right or Key.Home or Key.End or Key.PageUp or Key.PageDown)
        {
            ((ListBox)sender).SetValue(OpensAllRowsPropertyKey, true);
        }
    }

    /// <summary>A row reached with Tab becomes the selected one, so that Tab continues with its buttons.</summary>
    private static void OnGotKeyboardFocus(object sender, KeyboardFocusChangedEventArgs e)
    {
        if (e.NewFocus is ListBoxItem { IsSelected: false } row) row.SetCurrentValue(Selector.IsSelectedProperty, true);
    }

    private static void Update(ListBox list) => list.SetValue(
        OpensAllRowsPropertyKey,
        // By item, not by index: an index means nothing to the generator of a grouped list.
        list.SelectedItem is not { } selected || list.ItemContainerGenerator.ContainerFromItem(selected) is null);
}
