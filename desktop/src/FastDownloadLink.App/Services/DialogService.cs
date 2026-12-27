using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using FastDownloadLink.App.Controls;

namespace FastDownloadLink.App.Services;

/// <summary>The dialogs of the app, centred on <see cref="Owner"/>.</summary>
public sealed class DialogService : IDialogService
{
    /// <summary>The main window, once it is shown.</summary>
    public Window? Owner { get; set; }

    public bool ConfirmClose(CloseRequest request)
    {
        var dialog = Create();
        dialog.LeftText = AppResources.Text("CloseStop");
        dialog.RightText = AppResources.Text("CloseKeep");

        void ShowCount() =>
            dialog.Message = AppResources.Text(request.RunningCount == 1 ? "CloseTitleOne" : "CloseTitleOther", request.RunningCount);
        void OnChanged(object? sender, PropertyChangedEventArgs e) => ShowCount();
        void OnFinished(object? sender, EventArgs e) => dialog.Close();

        ShowCount();
        request.PropertyChanged += OnChanged;
        request.Finished += OnFinished;
        try
        {
            dialog.ShowDialog();
        }
        finally
        {
            request.PropertyChanged -= OnChanged;
            request.Finished -= OnFinished;
        }

        return dialog.Result == ConfirmResult.Left;
    }

    public AlreadyDownloadedChoice AskAlreadyDownloaded(bool isArchive)
    {
        var dialog = Create();
        dialog.Message = AppResources.Text(isArchive ? "AlreadyDownloadedFile" : "AlreadyDownloaded");
        dialog.LeftText = AppResources.Text("ActionDownloadAgain");
        dialog.RightText = AppResources.Text("ActionOpen");
        dialog.ShowDialog();
        return dialog.Result switch
        {
            ConfirmResult.Left => AlreadyDownloadedChoice.DownloadAgain,
            ConfirmResult.Right => AlreadyDownloadedChoice.Open,
            _ => AlreadyDownloadedChoice.None,
        };
    }

    public DeleteChoice AskDelete()
    {
        var dialog = Create();
        dialog.Message = AppResources.Text("DeleteTitle");
        dialog.FirstChoice = AppResources.Text("DeleteHistoryOnly");
        dialog.SecondChoice = AppResources.Text("DeleteWithFile");
        dialog.LeftText = AppResources.Text("ActionDelete");
        dialog.RightText = AppResources.Text("ActionCancel");
        dialog.IsLeftDefault = true;
        dialog.ShowDialog();
        if (dialog.Result != ConfirmResult.Left) return DeleteChoice.None;
        return dialog.IsSecondChoice ? DeleteChoice.WithFile : DeleteChoice.HistoryOnly;
    }

    public string? ChooseFolder(string? start)
    {
        var dialog = (IFileDialog)new FileOpenDialog();
        try
        {
            dialog.GetOptions(out var options);
            dialog.SetOptions(options | PickFolders | ForceFileSystem);
            if (start != null && ShellItem(start) is { } folder)
            {
                dialog.SetFolder(folder);
                Marshal.ReleaseComObject(folder);
            }

            var owner = Owner == null ? IntPtr.Zero : new WindowInteropHelper(Owner).Handle;
            if (dialog.Show(owner) != 0) return null;
            dialog.GetResult(out var item);
            try
            {
                item.GetDisplayName(FileSystemPath, out var path);
                return path;
            }
            finally
            {
                Marshal.ReleaseComObject(item);
            }
        }
        catch (COMException)
        {
            return null;
        }
        finally
        {
            Marshal.ReleaseComObject(dialog);
        }
    }

    private ConfirmDialog Create()
    {
        var dialog = new ConfirmDialog();
        if (Owner is { IsVisible: true }) dialog.Owner = Owner;
        else dialog.WindowStartupLocation = WindowStartupLocation.CenterScreen;
        return dialog;
    }

    private static IShellItem? ShellItem(string path)
    {
        var id = typeof(IShellItem).GUID;
        return SHCreateItemFromParsingName(path, IntPtr.Zero, ref id, out var item) == 0 ? item : null;
    }

    private const uint PickFolders = 0x20;
    private const uint ForceFileSystem = 0x40;
    private const uint FileSystemPath = 0x80058000;

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern int SHCreateItemFromParsingName(string path, IntPtr context, ref Guid id, out IShellItem item);

    [ComImport]
    [Guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")]
    private class FileOpenDialog
    {
    }

    /// <summary>Methods in the order of the Windows interface; unused ones only keep their place.</summary>
    [ComImport]
    [Guid("42F85136-DB7E-439C-85F1-E4075D135FC8")]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IFileDialog
    {
        [PreserveSig]
        int Show(IntPtr owner);

        void SetFileTypes();

        void SetFileTypeIndex();

        void GetFileTypeIndex();

        void Advise();

        void Unadvise();

        void SetOptions(uint options);

        void GetOptions(out uint options);

        void SetDefaultFolder();

        void SetFolder(IShellItem folder);

        void GetFolder();

        void GetCurrentSelection();

        void SetFileName();

        void GetFileName();

        void SetTitle();

        void SetOkButtonLabel();

        void SetFileNameLabel();

        void GetResult(out IShellItem item);
    }

    [ComImport]
    [Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE")]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IShellItem
    {
        void BindToHandler();

        void GetParent();

        void GetDisplayName(uint kind, [MarshalAs(UnmanagedType.LPWStr)] out string name);
    }
}
