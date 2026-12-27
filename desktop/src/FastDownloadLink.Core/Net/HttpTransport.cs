using System;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Net;

/// <summary>
/// GET requests that only ever use HTTPS, also after a redirect, and that end when no data arrives for too long.
/// </summary>
internal sealed class HttpTransport : IDisposable
{
    private const int MaxRedirects = 5;

    private readonly HttpClient _client;
    private readonly bool _allowLoopbackHttp;
    private readonly TimeSpan _stallTimeout;

    /// <param name="stallTimeout">Longest wait for the next bytes.</param>
    /// <param name="allowLoopbackHttp">Accept plain HTTP from this machine.</param>
    public HttpTransport(TimeSpan stallTimeout, bool allowLoopbackHttp = false)
    {
        // The default of two connections per server would make parallel downloads wait for each other.
        ServicePointManager.DefaultConnectionLimit = Math.Max(ServicePointManager.DefaultConnectionLimit, 8);
        _stallTimeout = stallTimeout;
        _allowLoopbackHttp = allowLoopbackHttp;
        _client = new HttpClient(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false })
        {
            Timeout = Timeout.InfiniteTimeSpan, // Covers only the headers here; see StallGuard.
        };
        var version = Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        _client.DefaultRequestHeaders.UserAgent.ParseAdd("FastDownloadLink/" + version);
    }

    public StallGuard NewGuard(CancellationToken cancellationToken) => new(_stallTimeout, cancellationToken);

    /// <summary>Follows redirects by hand, because the target of each one has to be checked.</summary>
    /// <param name="prepare">Adds headers; called for every request of the chain.</param>
    /// <exception cref="TransferException"/>
    public async Task<HttpResponseMessage> SendAsync(Uri url, Action<HttpRequestMessage>? prepare, StallGuard guard)
    {
        for (var redirects = 0; ; redirects++)
        {
            var response = await SendOnceAsync(url, prepare, guard).ConfigureAwait(false);
            if (RedirectTarget(url, response) is not { } target) return response;
            response.Dispose();
            if (redirects == MaxRedirects) throw new TransferException("Too many redirects", canRetry: false);
            url = target;
        }
    }

    /// <exception cref="TransferException"/>
    public async Task<HttpResponseMessage> SendOnceAsync(Uri url, Action<HttpRequestMessage>? prepare, StallGuard guard)
    {
        var isHttps = string.Equals(url.Scheme, Uri.UriSchemeHttps, StringComparison.Ordinal);
        if (!isHttps && !(_allowLoopbackHttp && url.IsLoopback)) throw new TransferException("Not an HTTPS address", canRetry: false);
        using var request = new HttpRequestMessage(HttpMethod.Get, url);
        prepare?.Invoke(request);
        guard.Restart();
        try
        {
            return await _client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, guard.Token).ConfigureAwait(false);
        }
        catch (Exception e) when (e is HttpRequestException or OperationCanceledException or IOException or WebException or ObjectDisposedException)
        {
            guard.ThrowIfEnded();
            throw new TransferException((e.InnerException ?? e).Message, canRetry: true, e);
        }
    }

    public static Uri? RedirectTarget(Uri url, HttpResponseMessage response)
    {
        var isRedirect = (int)response.StatusCode is 301 or 302 or 303 or 307 or 308;
        return isRedirect && response.Headers.Location is { } location ? new Uri(url, location) : null;
    }

    /// <exception cref="TransferException"/>
    public static async Task<int> ReadAsync(Stream body, byte[] buffer, StallGuard guard)
    {
        guard.Restart();
        try
        {
            var read = await body.ReadAsync(buffer, 0, buffer.Length, guard.Token).ConfigureAwait(false);
            guard.ThrowIfEnded();
            return read;
        }
        catch (Exception e) when (e is not (OperationCanceledException or TransferException) || guard.Token.IsCancellationRequested)
        {
            guard.ThrowIfEnded();
            throw new TransferException(e.GetType().Name + ": " + e.Message, canRetry: true, e);
        }
    }

    /// <summary>A small text body.</summary>
    /// <exception cref="AppException">Larger than <paramref name="maxBytes"/>.</exception>
    /// <exception cref="TransferException"/>
    public static async Task<string> ReadTextAsync(HttpResponseMessage response, int maxBytes, StallGuard guard)
    {
        // Cancelling a read is not reliable on .NET Framework; closing the stream is.
        using var closing = guard.Token.Register(response.Dispose);
        using var body = await OpenBodyAsync(response, guard).ConfigureAwait(false);
        using var text = new MemoryStream();
        var buffer = new byte[16 * 1024];
        int read;
        while ((read = await ReadAsync(body, buffer, guard).ConfigureAwait(false)) > 0)
        {
            if (text.Length + read > maxBytes) throw new AppException(ErrorCode.Unknown, "The answer is larger than expected");
            text.Write(buffer, 0, read);
        }

        return Encoding.UTF8.GetString(text.GetBuffer(), 0, (int)text.Length);
    }

    /// <exception cref="TransferException"/>
    public static async Task<Stream> OpenBodyAsync(HttpResponseMessage response, StallGuard guard)
    {
        try
        {
            return await response.Content.ReadAsStreamAsync().ConfigureAwait(false);
        }
        catch (Exception e) when (e is ObjectDisposedException or IOException or HttpRequestException or WebException)
        {
            guard.ThrowIfEnded();
            throw new TransferException(e.GetType().Name + ": " + e.Message, canRetry: true, e);
        }
    }

    public void Dispose() => _client.Dispose();
}

internal sealed class TransferException : Exception
{
    public TransferException(string message, bool canRetry, Exception? innerException = null, ErrorCode code = ErrorCode.Network)
        : base(message, innerException)
    {
        CanRetry = canRetry;
        Code = code;
    }

    public bool CanRetry { get; }

    public ErrorCode Code { get; }

    /// <summary>Only the host is named: a redirect target can hold an access token.</summary>
    public AppException ToAppException(Uri url) => new(Code, url.Host + ": " + Message, this);
}

/// <summary>Token that ends on cancellation or when no data arrives for too long.</summary>
internal sealed class StallGuard : IDisposable
{
    private readonly CancellationToken _cancellationToken;
    private readonly CancellationTokenSource _source;
    private readonly TimeSpan _timeout;

    public StallGuard(TimeSpan timeout, CancellationToken cancellationToken)
    {
        _timeout = timeout;
        _cancellationToken = cancellationToken;
        _source = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
    }

    public CancellationToken Token => _source.Token;

    public void Restart() => _source.CancelAfter(_timeout);

    public void ThrowIfEnded()
    {
        _cancellationToken.ThrowIfCancellationRequested();
        if (_source.IsCancellationRequested) throw new TransferException("No data received", canRetry: true, code: ErrorCode.Timeout);
    }

    public void Dispose() => _source.Dispose();
}
