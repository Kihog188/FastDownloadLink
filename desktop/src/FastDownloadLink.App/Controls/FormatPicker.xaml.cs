using System;
using System.Collections;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Data;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// Quality choices in up to two columns. Options are objects with Label, SizeText and AccessibleName; SelectedItem is one
/// of them and is compared by reference. A group without options is not shown.
/// </summary>
public partial class FormatPicker : UserControl
{
    public static readonly DependencyProperty VideoOptionsProperty = DependencyProperty.Register(
        nameof(VideoOptions), typeof(IEnumerable), typeof(FormatPicker), new PropertyMetadata(null, OnOptionsChanged));

    public static readonly DependencyProperty AudioOptionsProperty = DependencyProperty.Register(
        nameof(AudioOptions), typeof(IEnumerable), typeof(FormatPicker), new PropertyMetadata(null, OnOptionsChanged));

    /// <summary>The only option of an archive, shown without a group name.</summary>
    public static readonly DependencyProperty FileOptionProperty = DependencyProperty.Register(
        nameof(FileOption), typeof(object), typeof(FormatPicker), new PropertyMetadata(null, OnOptionsChanged));

    public static readonly DependencyProperty SelectedItemProperty = DependencyProperty.Register(
        nameof(SelectedItem),
        typeof(object),
        typeof(FormatPicker),
        new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.BindsTwoWayByDefault));

    public FormatPicker()
    {
        InitializeComponent();
        ShowGroups();
    }

    public IEnumerable? VideoOptions
    {
        get => (IEnumerable?)GetValue(VideoOptionsProperty);
        set => SetValue(VideoOptionsProperty, value);
    }

    public IEnumerable? AudioOptions
    {
        get => (IEnumerable?)GetValue(AudioOptionsProperty);
        set => SetValue(AudioOptionsProperty, value);
    }

    public object? FileOption
    {
        get => GetValue(FileOptionProperty);
        set => SetValue(FileOptionProperty, value);
    }

    public object? SelectedItem
    {
        get => GetValue(SelectedItemProperty);
        set => SetValue(SelectedItemProperty, value);
    }

    private static void OnOptionsChanged(DependencyObject d, DependencyPropertyChangedEventArgs e) => ((FormatPicker)d).ShowGroups();

    private static Visibility Shown(bool shown) => shown ? Visibility.Visible : Visibility.Collapsed;

    private void ShowGroups()
    {
        FileRow.Visibility = Shown(FileOption is not null);
        VideoGroup.Visibility = Shown(VideoOptions?.Cast<object>().Any() == true);
        AudioGroup.Visibility = Shown(AudioOptions?.Cast<object>().Any() == true);
    }

    private void OnChecked(object sender, RoutedEventArgs e) =>
        SetCurrentValue(SelectedItemProperty, ((FrameworkElement)sender).DataContext);
}

/// <summary>True when both bound values are the same instance.</summary>
public sealed class SameItemConverter : IMultiValueConverter
{
    public object Convert(object[] values, Type targetType, object? parameter, CultureInfo culture) =>
        ReferenceEquals(values[0], values[1]);

    public object[] ConvertBack(object value, Type[] targetTypes, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}
