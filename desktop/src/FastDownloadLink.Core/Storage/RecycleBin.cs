using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading.Tasks;

namespace FastDownloadLink.Core.Storage;

public enum DeleteResult
{
    Deleted,

    /// <summary>Another program has the file open, or it could not be deleted.</summary>
    InUse,
}

/// <summary>Deletes files the way File Explorer does.</summary>
internal static class RecycleBin
{
    private const uint Delete = 3;
    private const ushort Silent = 0x4;
    private const ushort NoConfirmation = 0x10;
    private const ushort AllowUndo = 0x40;
    private const ushort NoErrorUi = 0x400;

    /// <summary>Windows asks before it deletes a file for good, for example on a drive without a recycle bin.</summary>
    private const ushort WarnBeforeNuking = 0x4000;

    public static Task<DeleteResult> DeleteAsync(string path) => StaThread.RunAsync(() => DeleteNow(path));

    private static DeleteResult DeleteNow(string path)
    {
        if (!File.Exists(path)) return DeleteResult.Deleted;
        if (IsOpen(path)) return DeleteResult.InUse;
        var operation = new FileOperation
        {
            Function = Delete,
            From = path + "\0\0",
            Flags = Silent | NoConfirmation | AllowUndo | NoErrorUi | WarnBeforeNuking,
        };
        SHFileOperation(ref operation);
        return File.Exists(path) ? DeleteResult.InUse : DeleteResult.Deleted;
    }

    private static bool IsOpen(string path)
    {
        try
        {
            using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.None);
            return false;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return File.Exists(path);
        }
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, EntryPoint = "SHFileOperationW")]
    private static extern int SHFileOperation(ref FileOperation operation);

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct FileOperation
    {
        public IntPtr Window;
        public uint Function;
        [MarshalAs(UnmanagedType.LPWStr)] public string From;
        [MarshalAs(UnmanagedType.LPWStr)] public string? To;
        public ushort Flags;
        [MarshalAs(UnmanagedType.Bool)] public bool AnyAborted;
        public IntPtr NameMappings;
        [MarshalAs(UnmanagedType.LPWStr)] public string? ProgressTitle;
    }
}
