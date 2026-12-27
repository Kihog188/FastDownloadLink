using System;
using System.Threading.Tasks;
using System.Windows.Input;

namespace FastDownloadLink.App.Mvvm;

/// <summary>
/// A command whose availability never depends on its parameter, because WPF does not ask again when only that changes.
/// </summary>
public sealed class Command : ICommand
{
    private readonly Action<object?> _execute;
    private readonly Func<bool>? _canExecute;

    public Command(Action execute, Func<bool>? canExecute = null)
        : this(_ => execute(), canExecute)
    {
    }

    public Command(Action<object?> execute, Func<bool>? canExecute = null)
    {
        _execute = execute;
        _canExecute = canExecute;
    }

    public event EventHandler? CanExecuteChanged;

    /// <summary>An unexpected failure is thrown on the UI thread, like one of a synchronous command.</summary>
    public static Command Async(Func<Task> execute, Func<bool>? canExecute = null) => Async(_ => execute(), canExecute);

    public static Command Async(Func<object?, Task> execute, Func<bool>? canExecute = null) =>
        new(async parameter => await execute(parameter), canExecute);

    public bool CanExecute(object? parameter = null) => _canExecute?.Invoke() != false;

    public void Execute(object? parameter = null)
    {
        if (CanExecute(parameter)) _execute(parameter);
    }

    public void RaiseCanExecuteChanged() => CanExecuteChanged?.Invoke(this, EventArgs.Empty);
}
