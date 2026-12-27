using System.Windows.Input;

namespace FastDownloadLink.App.ViewModels;

/// <summary>A short message at the bottom of the window. A new one replaces it.</summary>
public sealed class Notice
{
    public Notice(string text, string? actionText = null, ICommand? actionCommand = null)
    {
        Text = text;
        ActionText = actionText;
        ActionCommand = actionCommand;
    }

    public string Text { get; }

    /// <summary>Null when there is no button.</summary>
    public string? ActionText { get; }

    /// <summary>Also dismisses the notice.</summary>
    public ICommand? ActionCommand { get; }
}

public interface INoticeBoard
{
    void Show(Notice notice);
}

/// <summary>A button made by a view model.</summary>
public sealed class ActionItem
{
    public ActionItem(string text, ICommand command)
    {
        Text = text;
        Command = command;
    }

    public string Text { get; }

    public ICommand Command { get; }
}
