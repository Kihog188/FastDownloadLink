using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.IO.Pipes;
using System.Runtime.InteropServices;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;

namespace FastDownloadLink.App;

/// <summary>
/// One running app per Windows user. A second start asks the first one to come to the front and then ends,
/// or takes its place when that one is closing.
/// </summary>
public sealed class SingleInstance : IDisposable
{
    /// <summary>How long a second start tries to reach the first one, which can be slow on a busy computer.</summary>
    private static readonly TimeSpan ActivationTimeout = TimeSpan.FromSeconds(10);

    private readonly Mutex _mutex;
    private readonly string _pipeName;
    private readonly object _lock = new();
    private NamedPipeServerStream? _listening;
    private bool _stopped;

    private SingleInstance(Mutex mutex, string pipeName)
    {
        _mutex = mutex;
        _pipeName = pipeName;
    }

    /// <summary>
    /// Raised on a background thread when the app was started again: bring the window to the front. The other start gets
    /// its answer afterwards, unless <see cref="StopAnswering"/> was called by then.
    /// </summary>
    public event Action? Activated;

    /// <returns>Null when the app is already running; that one has then been asked to show itself.</returns>
    public static SingleInstance? TryStart() => TryStart("FastDownloadLink");

    internal static SingleInstance? TryStart(string name) => TryStart(name, ActivationTimeout);

    /// <summary>
    /// Until the first app has answered, it may just be ending: then its place is free soon and this start takes it.
    /// </summary>
    internal static SingleInstance? TryStart(string name, TimeSpan timeout)
    {
        var id = name + "-" + UserSid().Value;
        var waited = Stopwatch.StartNew();
        while (true)
        {
            if (TryCreateMutex(id) is { } mutex)
            {
                var instance = new SingleInstance(mutex, id);
                _ = Task.Run(instance.ListenAsync);
                return instance;
            }

            if (TryActivateOther(id) || waited.Elapsed >= timeout) return null;
            Thread.Sleep(50);
        }
    }

    /// <summary>
    /// The app is closing: other starts get no answer any more and wait until this app is gone. Its data is still in use,
    /// so its place stays taken until <see cref="Dispose"/>.
    /// </summary>
    public void StopAnswering()
    {
        lock (_lock)
        {
            _stopped = true;
            // Ends the wait. A cancellation token would throw here when the pipe is being closed at the same time.
            _listening?.Dispose();
        }
    }

    public void Dispose()
    {
        StopAnswering();
        _mutex.Dispose();
    }

    /// <returns>Null when another app has it.</returns>
    private static Mutex? TryCreateMutex(string id)
    {
        var security = new MutexSecurity();
        security.AddAccessRule(new MutexAccessRule(UserSid(), MutexRights.FullControl, AccessControlType.Allow));
        try
        {
            // The data belongs to the user, not to the session, so the name is valid for all sessions.
            var mutex = new Mutex(initiallyOwned: false, @"Global\" + id, out var isFirst, security);
            if (isFirst) return mutex;
            mutex.Dispose();
            return null;
        }
        catch (UnauthorizedAccessException)
        {
            return null; // It exists, but was made by an app with other rights, for example as administrator.
        }
    }

    private static SecurityIdentifier UserSid()
    {
        using var identity = WindowsIdentity.GetCurrent();
        return identity.User!;
    }

    /// <returns>False when the other one could not be reached or is ending.</returns>
    private static bool TryActivateOther(string pipeName)
    {
        try
        {
            using var pipe = new NamedPipeClientStream(".", pipeName, PipeDirection.InOut);
            pipe.Connect(250);
            // Windows only lets the program the user has just started take the foreground; this passes the right on.
            if (GetNamedPipeServerProcessId(pipe.SafePipeHandle, out var processId)) AllowSetForegroundWindow(processId);
            pipe.WriteByte(1);
            return pipe.ReadByte() == 1; // The pipe is closed without an answer when the other one is ending.
        }
        catch (Exception e) when (e is TimeoutException or IOException or UnauthorizedAccessException or Win32Exception)
        {
            return false; // Busy, still starting, or just ending.
        }
    }

    private async Task ListenAsync()
    {
        while (true)
        {
            try
            {
                using var pipe = CreatePipe();
                lock (_lock)
                {
                    if (_stopped) return;
                    _listening = pipe;
                }

                await pipe.WaitForConnectionAsync().ConfigureAwait(false);
                if (pipe.ReadByte() != 1) continue;
                Activated?.Invoke();
                pipe.WriteByte(1);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or ObjectDisposedException or OperationCanceledException)
            {
                await Task.Delay(200).ConfigureAwait(false);
            }
        }
    }

    private NamedPipeServerStream CreatePipe()
    {
        var security = new PipeSecurity();
        security.AddAccessRule(new PipeAccessRule(UserSid(), PipeAccessRights.FullControl, AccessControlType.Allow));
        return new NamedPipeServerStream(
            _pipeName, PipeDirection.InOut, 1, PipeTransmissionMode.Byte, PipeOptions.Asynchronous, 16, 16, security);
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetNamedPipeServerProcessId(SafePipeHandle pipe, out uint processId);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AllowSetForegroundWindow(uint processId);
}
