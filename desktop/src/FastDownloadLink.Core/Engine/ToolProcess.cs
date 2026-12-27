using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Engine;

public sealed class ToolResult
{
    internal ToolResult(int exitCode, string output, string errorOutput)
    {
        ExitCode = exitCode;
        Output = output;
        ErrorOutput = errorOutput;
    }

    public int ExitCode { get; }

    /// <summary>The whole stdout, or only its last lines when the caller received it line by line.</summary>
    public string Output { get; }

    /// <summary>The last lines of stderr.</summary>
    public string ErrorOutput { get; }
}

/// <summary>Runs a console program without a window and without a shell, together with everything it starts.</summary>
public static class ToolProcess
{
    public const int MaxOutputChars = 64 * 1024 * 1024;
    internal const int TailLines = 200;
    private const int MaxTailLineChars = 4096;

    /// <summary>Time for a tree to disappear after it was ended, and for output to drain after a normal exit.</summary>
    private static readonly TimeSpan Grace = TimeSpan.FromSeconds(2);

    /// <summary>
    /// Completes when the program and all its children have ended. Cancelling ends them first and then throws.
    /// </summary>
    /// <param name="arguments">One entry per argument, not quoted.</param>
    /// <param name="onLine">
    /// Receives each stdout line on a background thread. Without it the whole stdout is returned, up to
    /// <paramref name="maxOutputChars"/>.
    /// </param>
    /// <exception cref="AppException">The program could not be started, or printed too much.</exception>
    /// <exception cref="OperationCanceledException">Cancelled; no process of the tree is left.</exception>
    public static Task<ToolResult> RunAsync(
        string fileName,
        IReadOnlyList<string> arguments,
        string workingDirectory,
        Action<string>? onLine = null,
        int maxOutputChars = MaxOutputChars,
        CancellationToken cancellationToken = default)
    {
        var startInfo = new ProcessStartInfo
        {
            FileName = fileName,
            Arguments = CommandLine.Join(arguments),
            WorkingDirectory = workingDirectory,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardOutputEncoding = Encoding.UTF8,
            StandardErrorEncoding = Encoding.UTF8,
        };

        // Starting a process blocks for tens of milliseconds, more with an antivirus: not on the caller's thread.
        return Task.Run(() => RunAsync(startInfo, onLine, maxOutputChars, cancellationToken), cancellationToken);
    }

    private static async Task<ToolResult> RunAsync(
        ProcessStartInfo startInfo, Action<string>? onLine, int maxOutputChars, CancellationToken cancellationToken)
    {
        var name = Path.GetFileName(startInfo.FileName);
        using var job = CreateJob(name);
        using var process = new Process { StartInfo = startInfo, EnableRaisingEvents = true };
        var exited = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        process.Exited += (_, _) => exited.TrySetResult(true);
        Start(process, job, name);

        using var cancellation = cancellationToken.Register(job.Terminate);
        CloseInput(process);

        // Both pipes are read at the same time: a full pipe would block the program.
        var output = ReadOrEndAsync(
            onLine == null ? ReadAllAsync(process.StandardOutput, maxOutputChars, name) : ReadTailAsync(process.StandardOutput, onLine), job);
        var errorOutput = ReadOrEndAsync(ReadTailAsync(process.StandardError, null), job);
        var bothOutputs = Task.WhenAll(output, errorOutput);

        await exited.Task.ConfigureAwait(false);
        // A child left behind can keep a pipe open, so reading does not always end with the program.
        await CompletesWithin(bothOutputs, Grace).ConfigureAwait(false);
        job.Terminate();
        await WaitForEmptyAsync(job).ConfigureAwait(false);
        var complete = await CompletesWithin(bothOutputs, Grace).ConfigureAwait(false);

        cancellationToken.ThrowIfCancellationRequested();
        if (!complete) throw new AppException(ErrorCode.Unknown, name + ": output was not closed");
        await bothOutputs.ConfigureAwait(false);
        return new ToolResult(process.ExitCode, output.Result, errorOutput.Result);
    }

    private static JobObject CreateJob(string name)
    {
        try
        {
            return new JobObject();
        }
        catch (Win32Exception e)
        {
            throw StartFailure(name, e);
        }
    }

    private static void Start(Process process, JobObject job, string name)
    {
        try
        {
            process.Start();
        }
        catch (Exception e) when (e is Win32Exception or InvalidOperationException or IOException)
        {
            throw StartFailure(name, e);
        }

        try
        {
            job.Assign(process.Handle);
        }
        catch (Win32Exception e)
        {
            // A program that has already ended cannot be added, and does not need to be.
            if (process.WaitForExit(0)) return;
            KillOnly(process);
            throw StartFailure(name, e);
        }
    }

    private static AppException StartFailure(string name, Exception e) =>
        new(ErrorCode.Unknown, "Unable to start " + name + ": " + e.Message, e);

    private static void KillOnly(Process process)
    {
        try
        {
            process.Kill();
        }
        catch (Exception e) when (e is Win32Exception or InvalidOperationException)
        {
            // Ended in the meantime.
        }
    }

    /// <summary>Closes the stream below the writer, which could otherwise send a byte order mark first.</summary>
    private static void CloseInput(Process process)
    {
        try
        {
            process.StandardInput.BaseStream.Dispose();
        }
        catch (IOException)
        {
            // The program has already ended.
        }
    }

    /// <summary>When reading fails nobody empties the pipe any more, so the program must not go on.</summary>
    private static async Task<string> ReadOrEndAsync(Task<string> reading, JobObject job)
    {
        try
        {
            return await reading.ConfigureAwait(false);
        }
        catch
        {
            job.Terminate();
            throw;
        }
    }

    private static async Task<string> ReadAllAsync(StreamReader reader, int maxChars, string name)
    {
        var text = new StringBuilder();
        var buffer = new char[16 * 1024];
        int read;
        while ((read = await reader.ReadAsync(buffer, 0, buffer.Length).ConfigureAwait(false)) > 0)
        {
            if (text.Length + read > maxChars) throw new AppException(ErrorCode.Unknown, name + ": too much output");
            text.Append(buffer, 0, read);
        }

        return text.ToString();
    }

    private static async Task<string> ReadTailAsync(StreamReader reader, Action<string>? onLine)
    {
        var tail = new Queue<string>();
        while (await reader.ReadLineAsync().ConfigureAwait(false) is { } line)
        {
            onLine?.Invoke(line);
            tail.Enqueue(line.Length <= MaxTailLineChars ? line : line.Substring(0, MaxTailLineChars));
            if (tail.Count > TailLines) tail.Dequeue();
        }

        return string.Join("\n", tail);
    }

    private static async Task<bool> CompletesWithin(Task task, TimeSpan time) =>
        task == await Task.WhenAny(task, Task.Delay(time)).ConfigureAwait(false);

    /// <summary>Ended processes release their files slightly later than the call that ends them returns.</summary>
    private static async Task WaitForEmptyAsync(JobObject job)
    {
        var waited = Stopwatch.StartNew();
        while (job.ActiveProcesses > 0 && waited.Elapsed < Grace) await Task.Delay(15).ConfigureAwait(false);
    }
}
