using System;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Pixeldrain;

/// <summary>Tells a refusal of one file from a limit of the whole network or server.</summary>
public static class PixeldrainErrors
{
    /// <summary>
    /// Error code of a refused download. The value decides before the HTTP status. A 403 without a known reason is
    /// treated as a general limit.
    /// </summary>
    public static ErrorCode CodeFor(PixeldrainFailure failure)
    {
        switch (failure.Value)
        {
            case "file_rate_limited_captcha_required":
            case "virus_detected_captcha_required":
            case "hotlink_detected":
                return ErrorCode.FileLocked;
            case "ip_download_limited_captcha_required":
            case "server_overload_captcha_required":
            case "transfer_limit_exceeded":
            case "download_limit_exceeded":
            case "max_concurrent_downloads":
                return ErrorCode.RateLimited;
            case "not_found":
                return ErrorCode.PrivateOrRemoved;
        }

        return failure.HttpCode switch
        {
            404 or 451 => ErrorCode.PrivateOrRemoved,
            403 or 429 => ErrorCode.RateLimited,
            >= 500 and <= 599 => ErrorCode.Network,
            _ => ErrorCode.Unknown,
        };
    }

    /// <summary>
    /// Too many open connections from this network: the item can go back to the queue and wait for a running one,
    /// nothing is wrong with it.
    /// </summary>
    public static bool IsBusy(PixeldrainFailure failure) =>
        string.Equals(failure.Value, "max_concurrent_downloads", StringComparison.Ordinal);
}
