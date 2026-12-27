using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.App.Services;

public enum OpenFileResult
{
    /// <summary>Handed over to Windows, which tells the user itself when that does not work.</summary>
    Opened,
    Missing,

    /// <summary>Neither media nor an archive: Windows could run it as a program.</summary>
    Refused,
}

/// <summary>
/// What the app asks Windows to do. Call it on the UI thread; whatever touches a file runs on another one, because a drive
/// that is gone can take seconds to answer.
/// </summary>
public interface IShellService
{
    /// <summary>Text on the clipboard, or null.</summary>
    string? ReadClipboard();

    /// <returns>False when another program holds the clipboard.</returns>
    bool WriteClipboard(string text);

    /// <summary>Opens a file with its default program. Without one Windows asks which to use.</summary>
    Task<OpenFileResult> OpenFileAsync(string path);

    /// <summary>Opens a folder and selects a file in it, or opens only the folder when the file is gone.</summary>
    /// <param name="path">Full path of the file, or null.</param>
    /// <returns>False when the folder is gone too.</returns>
    Task<bool> ShowInFolderAsync(string folder, string? path);

    /// <returns>False when nothing can open it.</returns>
    Task<bool> OpenWebPageAsync(string httpsUrl);
}

public sealed class ShellService : IShellService
{
    private const int NoAssociation = 1155;
    private const int CancelledByUser = 1223;

    private readonly Action<ProcessStartInfo> _start;

    public ShellService()
        : this(info => Process.Start(info)?.Dispose())
    {
    }

    /// <param name="start">Starts a program or throws a <see cref="Win32Exception"/>.</param>
    internal ShellService(Action<ProcessStartInfo> start) => _start = start;

    public string? ReadClipboard()
    {
        for (var attempt = 1; ; attempt++)
        {
            try
            {
                return Clipboard.ContainsText() ? Clipboard.GetText() : null;
            }
            catch (ExternalException) when (attempt < 5)
            {
                Thread.Sleep(20);
            }
            catch (ExternalException)
            {
                return null;
            }
        }
    }

    public bool WriteClipboard(string text)
    {
        try
        {
            // Tries several times by itself. The text stays available after the app was closed.
            Clipboard.SetDataObject(text, copy: true);
            return true;
        }
        catch (ExternalException)
        {
            return false;
        }
    }

    public Task<OpenFileResult> OpenFileAsync(string path) => StaThread.RunAsync(() =>
    {
        if (!FileNames.CanOpen(path)) return OpenFileResult.Refused;
        if (!File.Exists(path)) return OpenFileResult.Missing;
        var error = Start(new ProcessStartInfo(path) { UseShellExecute = true, WorkingDirectory = Path.GetDirectoryName(path) });
        if (error == NoAssociation) Start(new ProcessStartInfo(path) { UseShellExecute = true, Verb = "openas" });
        return OpenFileResult.Opened;
    });

    public Task<bool> ShowInFolderAsync(string folder, string? path) => StaThread.RunAsync(() =>
    {
        if (!Directory.Exists(folder)) return false;
        if (path == null || !File.Exists(path) || !Select(path)) Start(new ProcessStartInfo(folder) { UseShellExecute = true });
        return true;
    });

    public Task<bool> OpenWebPageAsync(string httpsUrl)
    {
        if (!httpsUrl.StartsWith("https://", StringComparison.Ordinal)) throw new ArgumentException("Not an HTTPS address", nameof(httpsUrl));
        return StaThread.RunAsync(() => Start(new ProcessStartInfo(httpsUrl) { UseShellExecute = true }) is 0 or CancelledByUser);
    }

    /// <returns>The error number of Windows, or 0.</returns>
    private int Start(ProcessStartInfo info)
    {
        try
        {
            _start(info);
            return 0;
        }
        catch (Win32Exception e)
        {
            return e.NativeErrorCode;
        }
    }

    /// <summary>Uses no command line, so no character of the path has a special meaning.</summary>
    private static bool Select(string path)
    {
        var item = ILCreateFromPath(path);
        if (item == IntPtr.Zero) return false;
        try
        {
            return SHOpenFolderAndSelectItems(item, 0, IntPtr.Zero, 0) == 0;
        }
        finally
        {
            ILFree(item);
        }
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, EntryPoint = "ILCreateFromPathW")]
    private static extern IntPtr ILCreateFromPath(string path);

    [DllImport("shell32.dll")]
    private static extern void ILFree(IntPtr item);

    [DllImport("shell32.dll")]
    private static extern int SHOpenFolderAndSelectItems(IntPtr folder, uint count, IntPtr items, uint flags);
}
