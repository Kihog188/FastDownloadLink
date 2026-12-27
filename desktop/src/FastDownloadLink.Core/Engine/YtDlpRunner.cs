using System;
using System.Collections.Generic;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Tools;

namespace FastDownloadLink.Core.Engine;

/// <summary>The installed programs of one run.</summary>
public sealed class ToolSet
{
    public ToolSet(string ytDlpPath, YtDlpToolPaths helpers)
    {
        YtDlpPath = ytDlpPath;
        Helpers = helpers;
    }

    public string YtDlpPath { get; }

    public YtDlpToolPaths Helpers { get; }
}

/// <summary>Starts yt-dlp and turns a failed run into an <see cref="AppException"/>.</summary>
public sealed class YtDlpRunner
{
    private readonly Func<ToolSet?> _tools;

    /// <param name="tools">Asked before every run, so a new version is used from the next run on.</param>
    public YtDlpRunner(Func<ToolSet?> tools) => _tools = tools;

    /// <summary>Raw output of <c>yt-dlp -J</c>.</summary>
    /// <param name="options">Added to the usual ones.</param>
    public async Task<string> ReadInfoAsync(string url, IReadOnlyList<string> options, CancellationToken cancellationToken)
    {
        var tools = Tools();
        var arguments = YtDlpArgs.Info(tools.Helpers, url, options);
        var result = await RunAsync(tools, arguments, Path.GetDirectoryName(tools.YtDlpPath)!, null, false, cancellationToken)
            .ConfigureAwait(false);
        return result.Output;
    }

    /// <summary>One download run in <paramref name="workingDirectory"/>.</summary>
    /// <param name="arguments">Builds the argument list for the given helper programs.</param>
    /// <param name="onLine">Receives every stdout line on a background thread.</param>
    internal Task DownloadAsync(
        Func<YtDlpToolPaths, IReadOnlyList<string>> arguments,
        string workingDirectory,
        Action<string> onLine,
        bool rateLimitSignals,
        CancellationToken cancellationToken)
    {
        var tools = Tools();
        return RunAsync(tools, arguments(tools.Helpers), workingDirectory, onLine, rateLimitSignals, cancellationToken);
    }

    private static async Task<ToolResult> RunAsync(
        ToolSet tools,
        IReadOnlyList<string> arguments,
        string workingDirectory,
        Action<string>? onLine,
        bool rateLimitSignals,
        CancellationToken cancellationToken)
    {
        var result = await ToolProcess
            .RunAsync(tools.YtDlpPath, arguments, workingDirectory, onLine, cancellationToken: cancellationToken)
            .ConfigureAwait(false);
        if (result.ExitCode == 0) return result;
        var code = YtDlpErrorMapper.Map(result.ErrorOutput, rateLimitSignals);
        var detail = YtDlpErrorMapper.Shorten(LogText.WithoutUrlSecrets(result.ErrorOutput));
        throw new AppException(code, string.IsNullOrEmpty(detail) ? "yt-dlp exit code " + result.ExitCode : detail);
    }

    private ToolSet Tools() => _tools() ?? throw ToolsUnavailableException.Create();
}
