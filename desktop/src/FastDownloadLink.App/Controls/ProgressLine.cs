using System;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// Thin progress bar of a download row. It has no automation peer on purpose: the name of the row already says the
/// percentage, and screen readers would announce every change of a progress bar.
/// </summary>
public sealed class ProgressLine : FrameworkElement
{
    /// <summary>0 to 100.</summary>
    public static readonly DependencyProperty ValueProperty = DependencyProperty.Register(
        nameof(Value), typeof(double), typeof(ProgressLine), Rendered(0.0));

    public static readonly DependencyProperty IsIndeterminateProperty = DependencyProperty.Register(
        nameof(IsIndeterminate), typeof(bool), typeof(ProgressLine), Rendered(false, (d, _) => ((ProgressLine)d).UpdateAnimation()));

    public static readonly DependencyProperty FillProperty = DependencyProperty.Register(
        nameof(Fill), typeof(Brush), typeof(ProgressLine), Rendered(null));

    public static readonly DependencyProperty TrackProperty = DependencyProperty.Register(
        nameof(Track), typeof(Brush), typeof(ProgressLine), Rendered(null));

    private const double Radius = 2;
    private const double SegmentShare = 0.3;

    /// <summary>Left edge of the moving segment as a share of the width; also its place while standing still.</summary>
    private static readonly DependencyProperty SegmentStartProperty = DependencyProperty.Register(
        "SegmentStart", typeof(double), typeof(ProgressLine), Rendered(0.28));

    public ProgressLine() => IsVisibleChanged += (_, _) => UpdateAnimation();

    public double Value
    {
        get => (double)GetValue(ValueProperty);
        set => SetValue(ValueProperty, value);
    }

    public bool IsIndeterminate
    {
        get => (bool)GetValue(IsIndeterminateProperty);
        set => SetValue(IsIndeterminateProperty, value);
    }

    public Brush? Fill
    {
        get => (Brush?)GetValue(FillProperty);
        set => SetValue(FillProperty, value);
    }

    public Brush? Track
    {
        get => (Brush?)GetValue(TrackProperty);
        set => SetValue(TrackProperty, value);
    }

    protected override void OnRender(DrawingContext drawingContext)
    {
        var bounds = new Rect(RenderSize);
        drawingContext.DrawRoundedRectangle(Track, null, bounds, Radius, Radius);
        var filled = IsIndeterminate
            ? new Rect(bounds.Width * (double)GetValue(SegmentStartProperty), 0, bounds.Width * SegmentShare, bounds.Height)
            : new Rect(0, 0, bounds.Width * Math.Max(0, Math.Min(100, Value)) / 100, bounds.Height);
        drawingContext.PushClip(new RectangleGeometry(bounds, Radius, Radius));
        drawingContext.DrawRoundedRectangle(Fill, null, filled, Radius, Radius);
        drawingContext.Pop();
    }

    private static FrameworkPropertyMetadata Rendered(object? defaultValue, PropertyChangedCallback? changed = null) =>
        new(defaultValue, FrameworkPropertyMetadataOptions.AffectsRender, changed);

    private void UpdateAnimation()
    {
        if (!IsIndeterminate || !IsVisible || !SystemParameters.ClientAreaAnimation)
        {
            BeginAnimation(SegmentStartProperty, null);
            return;
        }

        var animation = new DoubleAnimation(-SegmentShare, 1, TimeSpan.FromSeconds(1.5)) { RepeatBehavior = RepeatBehavior.Forever };
        Timeline.SetDesiredFrameRate(animation, 30);
        BeginAnimation(SegmentStartProperty, animation);
    }
}
