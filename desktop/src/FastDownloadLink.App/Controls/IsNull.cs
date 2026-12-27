using System;
using System.Globalization;
using System.Windows.Data;

namespace FastDownloadLink.App.Controls;

/// <summary>For triggers that need "has a value", which a trigger cannot test by itself.</summary>
public sealed class IsNull : IValueConverter
{
    public static IsNull Instance { get; } = new();

    public object Convert(object? value, Type targetType, object? parameter, CultureInfo culture) => value is null;

    public object ConvertBack(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}
