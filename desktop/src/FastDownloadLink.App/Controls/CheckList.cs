using System.Windows.Automation;
using System.Windows.Automation.Peers;
using System.Windows.Automation.Provider;
using System.Windows.Controls;
using FastDownloadLink.App.ViewModels;

namespace FastDownloadLink.App.Controls;

/// <summary>
/// List of <see cref="FileItemViewModel"/> whose rows are checked and not selected. Screen readers stay on the row, not on
/// the box inside it, so the row itself tells whether it is checked.
/// </summary>
public sealed class CheckList : ListBox
{
    /// <summary>Changes one row as the user asked for, and lets screen readers say so.</summary>
    public void Toggle(FileItemViewModel file)
    {
        if (!file.CanSelect) return;
        var before = StateOf(file);
        file.IsChecked = !file.IsChecked;
        if (!AutomationPeer.ListenerExists(AutomationEvents.PropertyChanged)) return;
        (UIElementAutomationPeer.FromElement(this) as ListPeer)?.RowOf(file)?.RaisePropertyChangedEvent(
            TogglePatternIdentifiers.ToggleStateProperty, before, StateOf(file));
    }

    protected override AutomationPeer OnCreateAutomationPeer() => new ListPeer(this);

    private static ToggleState StateOf(FileItemViewModel file) => file.IsChecked ? ToggleState.On : ToggleState.Off;

    private sealed class ListPeer : ListBoxAutomationPeer
    {
        public ListPeer(CheckList owner)
            : base(owner)
        {
        }

        public ItemAutomationPeer? RowOf(object item) => FindOrCreateItemAutomationPeer(item);

        protected override ItemAutomationPeer CreateItemAutomationPeer(object item) => new RowPeer(item, this);
    }

    private sealed class RowPeer : ListBoxItemAutomationPeer, IToggleProvider
    {
        private readonly ListPeer _list;

        public RowPeer(object item, ListPeer list)
            : base(item, list) => _list = list;

        public ToggleState ToggleState => Item is FileItemViewModel file ? StateOf(file) : ToggleState.Off;

        public void Toggle()
        {
            if (Item is not FileItemViewModel { CanSelect: true } file) throw new ElementNotEnabledException();
            ((CheckList)_list.Owner).Toggle(file);
        }

        public override object? GetPattern(PatternInterface patternInterface) =>
            patternInterface == PatternInterface.Toggle ? this : base.GetPattern(patternInterface);
    }
}
