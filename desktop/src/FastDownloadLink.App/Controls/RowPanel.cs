using System.Windows;
using System.Windows.Controls;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// Takes the whole available width up to MaxWidth. With HorizontalAlignment Left the rows stay at the left edge of a
/// wide window, while the scroll bar stays at the right edge.
/// </summary>
public sealed class RowPanel : VirtualizingStackPanel
{
    protected override Size MeasureOverride(Size constraint)
    {
        var size = base.MeasureOverride(constraint);
        return double.IsInfinity(constraint.Width) ? size : new Size(constraint.Width, size.Height);
    }
}
