using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using FastDownloadLink.App.Services;

namespace FastDownloadLink.App.Controls;

public enum ConfirmResult
{
    /// <summary>Closed with Esc, Alt+F4, the title bar button or by code.</summary>
    Dismissed,
    Left,
    Right,
}

/// <summary>
/// A question with two buttons and optionally two radio buttons. Set the properties and <see cref="Window.Owner"/>, call
/// ShowDialog, then read <see cref="Result"/>. Message may change while the dialog is open.
/// </summary>
public partial class ConfirmDialog : Window
{
    public static readonly DependencyProperty MessageProperty = Register(nameof(Message));
    public static readonly DependencyProperty LeftTextProperty = Register(nameof(LeftText));
    public static readonly DependencyProperty RightTextProperty = Register(nameof(RightText));

    /// <summary>The radio buttons are shown when this is set; the first one starts checked.</summary>
    public static readonly DependencyProperty FirstChoiceProperty = Register(nameof(FirstChoice));
    public static readonly DependencyProperty SecondChoiceProperty = Register(nameof(SecondChoice));

    public static readonly DependencyProperty IsLeftDefaultProperty = DependencyProperty.Register(
        nameof(IsLeftDefault), typeof(bool), typeof(ConfirmDialog), new PropertyMetadata(false, (d, _) => ((ConfirmDialog)d).UpdateButtons()));

    public ConfirmDialog()
    {
        InitializeComponent();
        UpdateButtons();
        TitleBar.Follow(this);
        SourceInitialized += (_, _) => TitleBar.HideIcon(this);
        Loaded += (_, _) => FocusFirst();
    }

    public ConfirmResult Result { get; private set; }

    public bool IsSecondChoice => Second.IsChecked == true;

    public string? Message
    {
        get => (string?)GetValue(MessageProperty);
        set => SetValue(MessageProperty, value);
    }

    public string? LeftText
    {
        get => (string?)GetValue(LeftTextProperty);
        set => SetValue(LeftTextProperty, value);
    }

    public string? RightText
    {
        get => (string?)GetValue(RightTextProperty);
        set => SetValue(RightTextProperty, value);
    }

    public string? FirstChoice
    {
        get => (string?)GetValue(FirstChoiceProperty);
        set => SetValue(FirstChoiceProperty, value);
    }

    public string? SecondChoice
    {
        get => (string?)GetValue(SecondChoiceProperty);
        set => SetValue(SecondChoiceProperty, value);
    }

    /// <summary>Which button Enter presses; it is also the accented one. The right button by default.</summary>
    public bool IsLeftDefault
    {
        get => (bool)GetValue(IsLeftDefaultProperty);
        set => SetValue(IsLeftDefaultProperty, value);
    }

    protected override void OnPreviewKeyDown(KeyEventArgs e)
    {
        // A key still held from before the dialog opened must not answer it.
        if (e.IsRepeat && e.Key is Key.Enter or Key.Escape or Key.Space)
        {
            e.Handled = true;
        }
        else if (e.Key == Key.Escape)
        {
            e.Handled = true;
            Close();
        }
        else if (e.Key == Key.Enter && e.OriginalSource is RadioButton)
        {
            // A radio button takes Enter for itself; it means the default answer here.
            e.Handled = true;
            Finish(IsLeftDefault ? ConfirmResult.Left : ConfirmResult.Right);
        }

        base.OnPreviewKeyDown(e);
    }

    private static DependencyProperty Register(string name) => DependencyProperty.Register(
        name, typeof(string), typeof(ConfirmDialog), new PropertyMetadata(null, (d, _) => ((ConfirmDialog)d).UpdateChoices()));

    private void UpdateChoices() =>
        Choices.Visibility = string.IsNullOrEmpty(FirstChoice) ? Visibility.Collapsed : Visibility.Visible;

    private void UpdateButtons()
    {
        SetDefault(LeftButton, IsLeftDefault);
        SetDefault(RightButton, !IsLeftDefault);
    }

    private static void SetDefault(Button button, bool isDefault)
    {
        button.IsDefault = isDefault;
        button.SetResourceReference(StyleProperty, isDefault ? "PrimaryButton" : "StandardButton");
    }

    private void FocusFirst()
    {
        if (Choices.IsVisible)
        {
            First.Focus();
        }
        else
        {
            (IsLeftDefault ? LeftButton : RightButton).Focus();
        }
    }

    private void OnLeftClick(object sender, RoutedEventArgs e) => Finish(ConfirmResult.Left);

    private void OnRightClick(object sender, RoutedEventArgs e) => Finish(ConfirmResult.Right);

    private void Finish(ConfirmResult result)
    {
        Result = result;
        Close();
    }
}
