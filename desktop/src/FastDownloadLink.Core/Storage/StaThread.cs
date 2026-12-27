using System;
using System.Threading;
using System.Threading.Tasks;

namespace FastDownloadLink.Core.Storage;

/// <summary>
/// Runs calls of the Windows shell. They expect a single threaded apartment and can take seconds when a drive or a
/// network share does not answer, so neither the UI thread nor a pool thread is the right place.
/// </summary>
public static class StaThread
{
    public static Task<T> RunAsync<T>(Func<T> work)
    {
        var done = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        var thread = new Thread(() =>
        {
            try
            {
                done.SetResult(work());
            }
            catch (Exception e)
            {
                done.SetException(e);
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.IsBackground = true;
        thread.Start();
        return done.Task;
    }
}
