using System;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Net;

namespace FastDownloadLink.Core.Pixeldrain;

/// <summary>Reads file and list information.</summary>
public sealed class PixeldrainClient : IDisposable
{
    private const int MaxBodyBytes = 8 * 1024 * 1024;

    private readonly HttpTransport _transport;
    private readonly Uri _root;
    private readonly TimeSpan _timeout;

    public PixeldrainClient()
        : this(new Uri(PixeldrainMapper.BaseUrl + "/"), TimeSpan.FromSeconds(30))
    {
    }

    /// <param name="root">Address of the server; plain HTTP is accepted when it is this machine.</param>
    /// <param name="timeout">Limit for one complete answer.</param>
    internal PixeldrainClient(Uri root, TimeSpan timeout)
    {
        _root = root;
        _timeout = timeout;
        _transport = new HttpTransport(timeout, allowLoopbackHttp: root.IsLoopback);
    }

    /// <exception cref="AppException"/>
    public async Task<MediaInfo> FileAsync(string id, CancellationToken cancellationToken) =>
        PixeldrainMapper.File(await GetAsync<PixeldrainFileDto>("api/file/" + id + "/info", "file=" + id, cancellationToken).ConfigureAwait(false));

    /// <summary>A list with one usable file gives that file.</summary>
    /// <exception cref="AppException"/>
    public async Task<LinkContent> ListAsync(string id, CancellationToken cancellationToken) =>
        PixeldrainMapper.List(await GetAsync<PixeldrainListDto>("api/list/" + id, "list=" + id, cancellationToken).ConfigureAwait(false), id);

    public void Dispose() => _transport.Dispose();

    private async Task<T> GetAsync<T>(string path, string what, CancellationToken cancellationToken)
        where T : class
    {
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        limit.CancelAfter(_timeout);
        try
        {
            using var guard = _transport.NewGuard(limit.Token);
            using var response = await _transport.SendAsync(new Uri(_root, path), null, guard).ConfigureAwait(false);
            var body = await HttpTransport.ReadTextAsync(response, MaxBodyBytes, guard).ConfigureAwait(false);
            var result = PixeldrainResponse<T>.Parse((int)response.StatusCode, body);
            return result.Body ?? throw PixeldrainMapper.Failure(result.Failure!, what);
        }
        catch (Exception e)
        {
            cancellationToken.ThrowIfCancellationRequested();
            throw PixeldrainMapper.Exception(e, what);
        }
    }
}
