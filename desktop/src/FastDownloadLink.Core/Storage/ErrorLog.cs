using System;
using System.IO;
using System.Text;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Storage;

/// <summary>
/// Technical details of failures, one JSON object per line, only on this machine. The file and one older file together
/// stay below 1 MB.
/// </summary>
public sealed class ErrorLog
{
    internal const string OldSuffix = ".old";

    private const int MaxFileBytes = 500 * 1024;

    private readonly object _gate = new();
    private readonly string _path;
    private readonly string _appVersion;
    private readonly Func<string?> _engineVersion;

    public ErrorLog(string path, string appVersion, Func<string?> engineVersion)
    {
        _path = path;
        _appVersion = appVersion;
        _engineVersion = engineVersion;
    }

    /// <summary>An unexpected exception that ends the app. The start of the text is kept: it has the message and the origin.</summary>
    public void AppendCrash(Exception exception)
    {
        var text = "crash: " + exception;
        Append(ErrorCode.Unknown, text.Length <= YtDlpErrorMapper.MaxDetailLength ? text : text.Substring(0, YtDlpErrorMapper.MaxDetailLength));
    }

    /// <summary>Never throws. Queries and user names of URLs are removed.</summary>
    public void Append(ErrorCode code, string? detail, Platform? platform = null)
    {
        var line = JsonConvert.SerializeObject(
            new
            {
                time = DateTimeOffset.UtcNow.ToString("o", System.Globalization.CultureInfo.InvariantCulture),
                code = code.ToString(),
                platform = platform?.ToString(),
                app = _appVersion,
                engine = _engineVersion(),
                detail = YtDlpErrorMapper.Shorten(LogText.WithoutUrlSecrets(detail ?? "")),
            },
            JsonFormat.Settings);
        lock (_gate)
        {
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
                var file = new FileInfo(_path);
                if (file.Exists && file.Length > MaxFileBytes)
                {
                    File.Delete(_path + OldSuffix);
                    File.Move(_path, _path + OldSuffix);
                }

                File.AppendAllText(_path, line + "\n", new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Logging must not cause another failure.
            }
        }
    }
}
