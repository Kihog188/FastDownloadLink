using System;
using System.IO;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Storage;

internal static class FileErrors
{
    private const int HandleDiskFull = unchecked((int)0x80070027);
    private const int DiskFull = unchecked((int)0x80070070);

    /// <summary>Maps an <see cref="IOException"/> or <see cref="UnauthorizedAccessException"/> of a file operation.</summary>
    public static AppException ToAppException(Exception e)
    {
        var code = e switch
        {
            UnauthorizedAccessException => ErrorCode.StoragePermissionDenied,
            IOException { HResult: DiskFull or HandleDiskFull } => ErrorCode.NoSpace,
            _ => ErrorCode.Unknown,
        };
        return new AppException(code, e.GetType().Name + ": " + e.Message, e);
    }
}
