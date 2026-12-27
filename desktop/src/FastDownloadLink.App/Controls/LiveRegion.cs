using System;
using System.ComponentModel;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Automation.Peers;
using System.Windows.Controls;
using System.Windows.Threading;

namespace FastDownloadLink.App.Controls;

/// <summary>Screen readers read the text block when it appears and whenever its text changes.</summary>
public static class LiveRegion
{
    public static readonly DependencyProperty IsEnabledProperty = DependencyProperty.RegisterAttached(
        "IsEnabled", typeof(bool), typeof(LiveRegion), new PropertyMetadata(false, OnIsEnabledChanged));

    private static readonly DependencyPropertyDescriptor TextDescriptor =
        DependencyPropertyDescriptor.FromProperty(TextBlock.TextProperty, typeof(TextBlock));

    public static bool GetIsEnabled(DependencyObject element) => (bool)element.GetValue(IsEnabledProperty);

    public static void SetIsEnabled(DependencyObject element, bool value) => element.SetValue(IsEnabledProperty, value);

    public static void Announce(TextBlock text) => text.Dispatcher.BeginInvoke(DispatcherPriority.Background, new Action(() =>
    {
        if (!text.IsVisible || string.IsNullOrEmpty(text.Text)) return;
        UIElementAutomationPeer.CreatePeerForElement(text)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
    }));

    private static void OnIsEnabledChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is not TextBlock text || !(bool)e.NewValue) return;
        AutomationProperties.SetLiveSetting(text, AutomationLiveSetting.Polite);
        text.Loaded += OnLoaded;
        text.Unloaded += OnUnloaded;
    }

    private static void OnLoaded(object sender, RoutedEventArgs e)
    {
        TextDescriptor.RemoveValueChanged(sender, OnTextChanged);
        TextDescriptor.AddValueChanged(sender, OnTextChanged);
        Announce((TextBlock)sender);
    }

    private static void OnUnloaded(object sender, RoutedEventArgs e) => TextDescriptor.RemoveValueChanged(sender, OnTextChanged);

    private static void OnTextChanged(object? sender, EventArgs e) => Announce((TextBlock)sender!);
}
