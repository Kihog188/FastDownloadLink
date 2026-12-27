using System.Collections.Generic;
using System.Windows;
using System.Windows.Media;

namespace FastDownloadLink.App.Controls;

internal static class VisualTree
{
    public static T? Ancestor<T>(DependencyObject? element)
        where T : DependencyObject
    {
        while (element is not null and not T) element = VisualTreeHelper.GetParent(element);
        return element as T;
    }

    /// <summary>In tree order, which is the order on screen for stacked elements.</summary>
    public static IEnumerable<T> Descendants<T>(DependencyObject root)
        where T : DependencyObject
    {
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            if (child is T match) yield return match;
            foreach (var inner in Descendants<T>(child)) yield return inner;
        }
    }
}
