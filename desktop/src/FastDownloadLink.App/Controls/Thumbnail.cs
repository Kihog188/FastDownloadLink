using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Automation.Peers;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace FastDownloadLink.App.Controls;

/// <summary>Remote preview picture, decoded at the size it is shown. Set Width and Height.</summary>
public sealed class Thumbnail : Control
{
    public static readonly DependencyProperty UrlProperty = DependencyProperty.Register(
        nameof(Url), typeof(string), typeof(Thumbnail), new PropertyMetadata(null, (d, _) => ((Thumbnail)d).Load()));

    /// <summary>"ZIP", "RAR"… for an archive, otherwise null.</summary>
    public static readonly DependencyProperty ArchiveTypeProperty = DependencyProperty.Register(
        nameof(ArchiveType), typeof(string), typeof(Thumbnail));

    private static readonly DependencyPropertyKey PicturePropertyKey = DependencyProperty.RegisterReadOnly(
        nameof(Picture), typeof(ImageSource), typeof(Thumbnail), new PropertyMetadata(null));

    public static readonly DependencyProperty PictureProperty = PicturePropertyKey.DependencyProperty;

    private const int MaxCached = 200;
    private const double Radius = 4;

    // Rows are recycled while scrolling; without this each pass would download the pictures again.
    private static readonly Dictionary<string, BitmapImage> Cache = new(StringComparer.Ordinal);
    private static readonly Queue<string> CacheOrder = new();

    static Thumbnail()
    {
        FocusableProperty.OverrideMetadata(typeof(Thumbnail), new FrameworkPropertyMetadata(false));
    }

    public Thumbnail() => Loaded += (_, _) => Load();

    public string? Url
    {
        get => (string?)GetValue(UrlProperty);
        set => SetValue(UrlProperty, value);
    }

    public string? ArchiveType
    {
        get => (string?)GetValue(ArchiveTypeProperty);
        set => SetValue(ArchiveTypeProperty, value);
    }

    public ImageSource? Picture => (ImageSource?)GetValue(PictureProperty);

    /// <summary>The title next to the picture says everything, so screen readers skip it.</summary>
    protected override AutomationPeer OnCreateAutomationPeer() => new HiddenPeer(this);

    protected override void OnRenderSizeChanged(SizeChangedInfo sizeInfo)
    {
        base.OnRenderSizeChanged(sizeInfo);
        Clip = new RectangleGeometry(new Rect(RenderSize), Radius, Radius);
    }

    protected override void OnDpiChanged(DpiScale oldDpi, DpiScale newDpi)
    {
        base.OnDpiChanged(oldDpi, newDpi);
        Load();
    }

    private void Load()
    {
        // The scale of the monitor is known only once the element is in a window.
        if (!IsLoaded) return;
        SetValue(PicturePropertyKey, Find(Url, (int)Math.Ceiling(Width * VisualTreeHelper.GetDpi(this).DpiScaleX)));
    }

    private static BitmapImage? Find(string? url, int width)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)) return null;
        if (uri.Scheme != Uri.UriSchemeHttps && uri.Scheme != Uri.UriSchemeHttp) return null;

        var key = width + " " + uri.AbsoluteUri;
        if (Cache.TryGetValue(key, out var cached)) return cached;

        var image = new BitmapImage();
        // A picture that cannot be loaded leaves the plain frame; the next request tries again.
        image.DownloadFailed += (_, _) => Cache.Remove(key);
        image.DecodeFailed += (_, _) => Cache.Remove(key);
        try
        {
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.DecodePixelWidth = width;
            image.UriSource = uri;
            image.EndInit();
        }
        catch (Exception e) when (e is System.IO.IOException or NotSupportedException or InvalidOperationException
            or System.Net.WebException or ArgumentException)
        {
            return null;
        }

        Cache[key] = image;
        CacheOrder.Enqueue(key);
        if (CacheOrder.Count > MaxCached) Cache.Remove(CacheOrder.Dequeue());
        return image;
    }

    private sealed class HiddenPeer : FrameworkElementAutomationPeer
    {
        public HiddenPeer(Thumbnail owner)
            : base(owner)
        {
        }

        protected override bool IsControlElementCore() => false;

        protected override bool IsContentElementCore() => false;

        protected override List<AutomationPeer>? GetChildrenCore() => null;
    }
}
