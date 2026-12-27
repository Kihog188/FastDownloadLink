using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media.Animation;

namespace FastDownloadLink.App.Controls;

/// <summary>Takes the place of the preview while a link is read. Pulses unless Windows has animations turned off.</summary>
public partial class LoadingPlaceholder : UserControl
{
    public LoadingPlaceholder()
    {
        InitializeComponent();
        IsVisibleChanged += (_, _) => UpdateAnimation();
    }

    private void UpdateAnimation()
    {
        if (!IsVisible || !SystemParameters.ClientAreaAnimation)
        {
            Blocks.BeginAnimation(OpacityProperty, null);
            return;
        }

        var pulse = new DoubleAnimation(1, 0.5, TimeSpan.FromSeconds(1)) { AutoReverse = true, RepeatBehavior = RepeatBehavior.Forever };
        Timeline.SetDesiredFrameRate(pulse, 20);
        Blocks.BeginAnimation(OpacityProperty, pulse);
    }
}
