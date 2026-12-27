using System;
using System.IO;
using System.Runtime.InteropServices;

namespace FastDownloadLink.Core.Storage;

/// <summary>Where the app keeps its own data, separate for every Windows user.</summary>
public sealed class AppPaths
{
    private static readonly Guid DownloadsFolderId = new("374DE290-123F-4565-9164-39C4925E467B");

    public AppPaths()
        : this(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "FastDownloadLink"))
    {
    }

    public AppPaths(string root) => Root = root;

    public string Root { get; }

    public string Tools => Path.Combine(Root, "tools");

    public string Settings => Path.Combine(Root, "data", "settings.json");

    public string Downloads => Path.Combine(Root, "data", "downloads.json");

    public string InfoCache => Path.Combine(Root, "data", "info-cache");

    public string ErrorLog => Path.Combine(Root, "data", "error.log");

    /// <summary>"FastDL" in the Downloads folder of the user, wherever Windows has it now.</summary>
    public static string DefaultDownloadFolder()
    {
        string? downloads = null;
        if (SHGetKnownFolderPath(DownloadsFolderId, 0, IntPtr.Zero, out var path) == 0) downloads = Marshal.PtrToStringUni(path);
        Marshal.FreeCoTaskMem(path);
        downloads ??= Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
        return Path.Combine(downloads, "FastDL");
    }

    [DllImport("shell32.dll")]
    private static extern int SHGetKnownFolderPath([MarshalAs(UnmanagedType.LPStruct)] Guid id, uint flags, IntPtr token, out IntPtr path);
}
