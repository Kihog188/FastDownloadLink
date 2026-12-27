using System;

namespace FastDownloadLink.Core.Model;

/// <summary>
/// Failure carrying a user-facing <see cref="Code"/>. <see cref="Detail"/> is a shortened technical text for the
/// error log and must never be shown in the UI.
/// </summary>
public sealed class AppException : Exception
{
    public AppException(ErrorCode code, string? detail = null, Exception? innerException = null)
        : base(detail ?? code.ToString(), innerException)
    {
        Code = code;
        Detail = detail;
    }

    public ErrorCode Code { get; }

    public string? Detail { get; }
}
