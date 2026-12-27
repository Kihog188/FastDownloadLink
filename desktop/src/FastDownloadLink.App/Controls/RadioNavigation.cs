using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// Up and Down move through every radio button inside the element and check it at once. They stop at both ends; Left and
/// Right do nothing, so the focused row is always the checked one.
/// </summary>
public static class RadioNavigation
{
    public static readonly DependencyProperty IsEnabledProperty = DependencyProperty.RegisterAttached(
        "IsEnabled", typeof(bool), typeof(RadioNavigation), new PropertyMetadata(false, OnIsEnabledChanged));

    public static bool GetIsEnabled(DependencyObject element) => (bool)element.GetValue(IsEnabledProperty);

    public static void SetIsEnabled(DependencyObject element, bool value) => element.SetValue(IsEnabledProperty, value);

    private static void OnIsEnabledChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        var element = (UIElement)d;
        element.PreviewKeyDown -= OnPreviewKeyDown;
        if ((bool)e.NewValue) element.PreviewKeyDown += OnPreviewKeyDown;
    }

    private static void OnPreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key is not (Key.Up or Key.Down or Key.Left or Key.Right) || e.OriginalSource is not RadioButton current) return;
        e.Handled = true;
        if (e.Key is Key.Left or Key.Right) return;

        var buttons = VisualTree.Descendants<RadioButton>((DependencyObject)sender).Where(b => b.IsVisible && b.IsEnabled).ToList();
        var index = buttons.IndexOf(current) + (e.Key == Key.Down ? 1 : -1);
        var next = buttons[Math.Max(0, Math.Min(buttons.Count - 1, index))];
        next.SetCurrentValue(System.Windows.Controls.Primitives.ToggleButton.IsCheckedProperty, true);
        next.Focus();
    }
}
