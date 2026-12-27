using System;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Net;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.Core.Tools;

/// <summary>Downloads files over HTTPS. Partial files are continued. Every redirect must stay on HTTPS.</summary>
public sealed class HttpFileFetcher : IDisposable
{
    private const int MaxAttempts = 4;
    private const int BufferBytes = 81920;

    private readonly HttpTransport _transport;
    private readonly TimeSpan _retryDelay;

    public HttpFileFetcher()
        : this(allowLoopbackHttp: false, TimeSpan.FromSeconds(30), TimeSpan.FromSeconds(1))
    {
    }

    /// <param name="allowLoopbackHttp">Accept plain HTTP from this machine.</param>
    /// <param name="stallTimeout">Longest wait for the next bytes.</param>
    internal HttpFileFetcher(bool allowLoopbackHttp, TimeSpan stallTimeout, TimeSpan retryDelay)
    {
        _transport = new HttpTransport(stallTimeout, allowLoopbackHttp);
        _retryDelay = retryDelay;
    }

    /// <summary>Downloads to <paramref name="path"/>, continuing the file when it is already there.</summary>
    /// <param name="maxBytes">Larger files are refused.</param>
    /// <param name="onProgress">Bytes on disk and the total size when known.</param>
    /// <exception cref="AppException">Failed; what was received stays on disk.</exception>
    public Task DownloadAsync(
        Uri url, string path, long maxBytes, Action<long, long?>? onProgress, CancellationToken cancellationToken) =>
        RetryAsync(
            url,
            async guard =>
            {
                await DownloadOnceAsync(url, path, maxBytes, onProgress, guard).ConfigureAwait(false);
                return true;
            },
            cancellationToken);

    /// <summary>A small text file.</summary>
    /// <exception cref="AppException"/>
    public Task<string> ReadTextAsync(Uri url, int maxBytes, CancellationToken cancellationToken) =>
        RetryAsync(
            url,
            async guard =>
            {
                using var response = await _transport.SendAsync(url, null, guard).ConfigureAwait(false);
                EnsureStatus(response, HttpStatusCode.OK);
                return await HttpTransport.ReadTextAsync(response, maxBytes, guard).ConfigureAwait(false);
            },
            cancellationToken);

    /// <summary>The address a page redirects to, without opening it.</summary>
    /// <exception cref="AppException"/>
    public Task<Uri> ReadRedirectAsync(Uri url, CancellationToken cancellationToken) =>
        RetryAsync(
            url,
            async guard =>
            {
                using var response = await _transport.SendOnceAsync(url, null, guard).ConfigureAwait(false);
                if (HttpTransport.RedirectTarget(url, response) is { } target) return target;
                throw new TransferException(StatusText(response), canRetry: IsTemporary(response));
            },
            cancellationToken);

    public void Dispose() => _transport.Dispose();

    private async Task<T> RetryAsync<T>(Uri url, Func<StallGuard, Task<T>> attempt, CancellationToken cancellationToken)
    {
        for (var number = 1; ; number++)
        {
            try
            {
                using var guard = _transport.NewGuard(cancellationToken);
                return await attempt(guard).ConfigureAwait(false);
            }
            catch (TransferException e) when (number < MaxAttempts && e.CanRetry)
            {
                await Task.Delay(_retryDelay, cancellationToken).ConfigureAwait(false);
            }
            catch (TransferException e)
            {
                throw e.ToAppException(url);
            }
        }
    }

    private Task<HttpResponseMessage> SendAsync(Uri url, long offset, StallGuard guard) => _transport.SendAsync(
        url,
        request =>
        {
            if (offset > 0) request.Headers.Range = new RangeHeaderValue(offset, null);
        },
        guard);

    private async Task DownloadOnceAsync(Uri url, string path, long maxBytes, Action<long, long?>? onProgress, StallGuard guard)
    {
        using var file = OpenFile(path);
        var offset = file.Length;
        var response = await SendAsync(url, offset, guard).ConfigureAwait(false);
        try
        {
            if (offset > 0 && !Continues(response, offset))
            {
                // Range refused or answered with another part: start over.
                Truncate(file);
                offset = 0;
                if (response.StatusCode != HttpStatusCode.OK)
                {
                    response.Dispose();
                    response = await SendAsync(url, offset, guard).ConfigureAwait(false);
                }
            }

            EnsureStatus(response, offset > 0 ? HttpStatusCode.PartialContent : HttpStatusCode.OK);
            var total = offset + response.Content.Headers.ContentLength;
            if (total > maxBytes) throw TooLarge();
            await CopyAsync(response, file, offset, total, maxBytes, onProgress, guard).ConfigureAwait(false);
        }
        finally
        {
            response.Dispose();
        }
    }

    private static async Task CopyAsync(
        HttpResponseMessage response,
        FileStream file,
        long received,
        long? total,
        long maxBytes,
        Action<long, long?>? onProgress,
        StallGuard guard)
    {
        file.Seek(received, SeekOrigin.Begin);
        onProgress?.Invoke(received, total);
        // Cancelling a read is not reliable on .NET Framework; closing the stream is.
        using var closing = guard.Token.Register(response.Dispose);
        using var body = await HttpTransport.OpenBodyAsync(response, guard).ConfigureAwait(false);
        var buffer = new byte[BufferBytes];
        int read;
        while ((read = await HttpTransport.ReadAsync(body, buffer, guard).ConfigureAwait(false)) > 0)
        {
            received += read;
            if (received > maxBytes) throw TooLarge();
            try
            {
                file.Write(buffer, 0, read);
            }
            catch (IOException e)
            {
                throw FileErrors.ToAppException(e);
            }

            onProgress?.Invoke(received, total);
        }

        if (total != null && received != total) throw new TransferException("The connection ended early", canRetry: true);
    }

    private static bool Continues(HttpResponseMessage response, long offset) =>
        response.StatusCode == HttpStatusCode.PartialContent && response.Content.Headers.ContentRange?.From == offset;

    private static void EnsureStatus(HttpResponseMessage response, HttpStatusCode expected)
    {
        if (response.StatusCode != expected) throw new TransferException(StatusText(response), IsTemporary(response));
    }

    private static bool IsTemporary(HttpResponseMessage response) => (int)response.StatusCode is 408 or 429 or >= 500;

    private static string StatusText(HttpResponseMessage response) => "HTTP Error " + (int)response.StatusCode;

    private static AppException TooLarge() => new(ErrorCode.Unknown, "The file is larger than expected");

    private static FileStream OpenFile(string path)
    {
        try
        {
            return new FileStream(path, FileMode.OpenOrCreate, FileAccess.Write, FileShare.Read);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            throw FileErrors.ToAppException(e);
        }
    }

    private static void Truncate(FileStream file)
    {
        file.SetLength(0);
        file.Seek(0, SeekOrigin.Begin);
    }
}
