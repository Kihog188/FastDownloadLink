using System;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Net;
using FastDownloadLink.Core.Storage;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Pixeldrain;

/// <summary>
/// Inner exception of an <see cref="AppException"/>: the source accepts no further connection right now, nothing is
/// wrong with the file.
/// </summary>
public sealed class PixeldrainBusyException : Exception
{
}

/// <summary>
/// Downloads one file over one connection, straight to disk. The partial file is <c>media.part</c>; <c>media.json</c>
/// next to it tells which source file it belongs to.
/// </summary>
public sealed class PixeldrainDownloader : IDisposable
{
    private const string PartName = "media.part";
    private const string StateName = "media.json";
    private const int BufferBytes = 128 * 1024;
    private const int MaxErrorBytes = 64 * 1024;

    /// <summary>After this much new content a lost connection counts as the first one again.</summary>
    private const long ProgressToForgetFailures = 8 * 1024 * 1024;

    private static readonly TimeSpan ProgressInterval = TimeSpan.FromMilliseconds(500);

    private readonly HttpTransport _transport;
    private readonly Uri _root;
    private readonly TimeSpan[] _retryDelays;

    public PixeldrainDownloader()
        : this(
            new Uri(PixeldrainMapper.BaseUrl + "/"),
            TimeSpan.FromSeconds(30),
            new[] { TimeSpan.FromSeconds(1), TimeSpan.FromSeconds(3), TimeSpan.FromSeconds(8) })
    {
    }

    /// <param name="root">Address of the server; plain HTTP is accepted when it is this machine.</param>
    /// <param name="stallTimeout">Longest wait for the next bytes.</param>
    /// <param name="retryDelays">One entry per new attempt after a connection problem. Limits are never retried.</param>
    internal PixeldrainDownloader(Uri root, TimeSpan stallTimeout, TimeSpan[] retryDelays)
    {
        _root = root;
        _retryDelays = retryDelays;
        _transport = new HttpTransport(stallTimeout, allowLoopbackHttp: root.IsLoopback);
    }

    /// <param name="fileId">Id of the file.</param>
    /// <param name="size">Size of the file when it was looked up.</param>
    /// <param name="workingDirectory">Folder used by this item only. A partial file in it is continued.</param>
    /// <param name="onProgress">Called on a background thread, at most twice a second plus once at the end.</param>
    /// <returns>Full path of the complete file.</returns>
    /// <exception cref="AppException">Failed; the received part stays on disk.</exception>
    public async Task<string> DownloadAsync(
        string fileId, long? size, string workingDirectory, Action<DownloadProgress>? onProgress, CancellationToken cancellationToken)
    {
        var run = new Run(this, fileId, size, workingDirectory, onProgress, cancellationToken);
        try
        {
            Directory.CreateDirectory(workingDirectory);
            var failures = 0;
            while (true)
            {
                var before = run.Received;
                try
                {
                    await run.AttemptAsync().ConfigureAwait(false);
                    return run.PartPath;
                }
                catch (TransferException e)
                {
                    if (run.Received - before >= ProgressToForgetFailures) failures = 0;
                    if (!e.CanRetry || failures == _retryDelays.Length)
                    {
                        throw new AppException(e.Code, "pixeldrain download file=" + fileId + " " + e.Message, e);
                    }

                    await Task.Delay(_retryDelays[failures++], cancellationToken).ConfigureAwait(false);
                }
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            cancellationToken.ThrowIfCancellationRequested();
            throw FileErrors.ToAppException(e);
        }
    }

    public void Dispose() => _transport.Dispose();

    /// <summary>What the partial file belongs to.</summary>
    private sealed class PartState
    {
        [JsonProperty("size")] public long Size { get; set; }

        [JsonProperty("etag")] public string? ETag { get; set; }

        [JsonProperty("lastModified")] public DateTimeOffset? LastModified { get; set; }
    }

    private sealed class Run
    {
        private readonly PixeldrainDownloader _owner;
        private readonly string _fileId;
        private readonly long? _size;
        private readonly string _directory;
        private readonly Action<DownloadProgress>? _onProgress;
        private readonly CancellationToken _cancellationToken;
        private readonly Stopwatch _clock = Stopwatch.StartNew();
        private readonly SpeedMeter _speed = new();
        private TimeSpan? _reported;

        public Run(
            PixeldrainDownloader owner,
            string fileId,
            long? size,
            string directory,
            Action<DownloadProgress>? onProgress,
            CancellationToken cancellationToken)
        {
            _owner = owner;
            _fileId = fileId;
            _size = size;
            _directory = directory;
            _onProgress = onProgress;
            _cancellationToken = cancellationToken;
        }

        public string PartPath => Path.Combine(_directory, PartName);

        /// <summary>Bytes on disk.</summary>
        public long Received { get; private set; }

        private string StatePath => Path.Combine(_directory, StateName);

        /// <summary>One request, or two when the partial file turns out to be useless.</summary>
        public async Task AttemptAsync()
        {
            using var file = new FileStream(PartPath, FileMode.OpenOrCreate, FileAccess.Write, FileShare.Read, BufferBytes);
            var state = ReadState();
            if (state == null || file.Length > state.Size) file.SetLength(0);
            Received = file.Length;
            if (state != null && Received == state.Size)
            {
                Report(state.Size, last: true);
                return;
            }

            if (await RequestAsync(file, Received > 0 ? state : null).ConfigureAwait(false)) return;
            file.SetLength(0);
            Received = 0;
            if (!await RequestAsync(file, null).ConfigureAwait(false)) throw new TransferException("Unexpected range", canRetry: false);
        }

        /// <returns>False when the server does not continue the partial file.</returns>
        private async Task<bool> RequestAsync(FileStream file, PartState? resume)
        {
            using var guard = _owner._transport.NewGuard(_cancellationToken);
            var url = new Uri(_owner._root, "api/file/" + _fileId);
            using var response = await _owner._transport.SendAsync(url, request => AddRange(request, resume), guard).ConfigureAwait(false);
            if (resume != null && response.StatusCode == HttpStatusCode.RequestedRangeNotSatisfiable) return false;
            if (!response.IsSuccessStatusCode || IsPage(response)) await ThrowFailureAsync(response, guard).ConfigureAwait(false);

            long total;
            if (response.StatusCode == HttpStatusCode.PartialContent)
            {
                var range = response.Content.Headers.ContentRange;
                if (resume == null || range?.From != Received || range?.Length != resume.Size) return false;
                total = resume.Size;
            }
            else
            {
                // The whole file: the partial one was refused or belongs to an older version of the source.
                file.SetLength(0);
                Received = 0;
                total = response.Content.Headers.ContentLength ?? _size
                    ?? throw new TransferException("The size of the file is not known", canRetry: false);
                if (_size != null && total != _size) await CheckSizeAsync(total, guard).ConfigureAwait(false);
                WriteState(response, total);
            }

            await CopyAsync(response, file, total, guard).ConfigureAwait(false);
            return true;
        }

        /// <summary>Another size than before is only accepted when the source itself now reports it.</summary>
        private async Task CheckSizeAsync(long total, StallGuard guard)
        {
            var url = new Uri(_owner._root, "api/file/" + _fileId + "/info");
            using var response = await _owner._transport.SendAsync(url, null, guard).ConfigureAwait(false);
            var body = await HttpTransport.ReadTextAsync(response, MaxErrorBytes, guard).ConfigureAwait(false);
            long? size = null;
            try
            {
                size = PixeldrainResponse<PixeldrainFileDto>.Parse((int)response.StatusCode, body).Body?.Size;
            }
            catch (JsonException)
            {
                // Treated like a different size.
            }

            if (size != total) throw new TransferException("Received " + total + " bytes instead of " + _size, canRetry: false, code: ErrorCode.Unknown);
        }

        private void AddRange(HttpRequestMessage request, PartState? resume)
        {
            if (resume == null) return;
            request.Headers.Range = new RangeHeaderValue(Received, null);
            // A changed source is then sent from the start instead of being joined to the old part.
            if (resume.ETag != null) request.Headers.IfRange = new RangeConditionHeaderValue(new EntityTagHeaderValue(resume.ETag));
            else if (resume.LastModified != null) request.Headers.IfRange = new RangeConditionHeaderValue(resume.LastModified.Value);
        }

        private async Task CopyAsync(HttpResponseMessage response, FileStream file, long total, StallGuard guard)
        {
            file.Seek(Received, SeekOrigin.Begin);
            Report(total, last: false);
            // Cancelling a read is not reliable on .NET Framework; closing the stream is.
            using var closing = guard.Token.Register(response.Dispose);
            using var body = await HttpTransport.OpenBodyAsync(response, guard).ConfigureAwait(false);
            var buffer = new byte[BufferBytes];
            int read;
            while ((read = await HttpTransport.ReadAsync(body, buffer, guard).ConfigureAwait(false)) > 0)
            {
                if (Received + read > total) throw new TransferException("More data than announced", canRetry: false);
                file.Write(buffer, 0, read);
                Received += read;
                Report(total, last: false);
            }

            if (Received != total) throw new TransferException("The connection ended early", canRetry: true);
            file.Flush(flushToDisk: true);
            Report(total, last: true);
        }

        /// <summary>A page or an error document that comes instead of the file, whatever the status says.</summary>
        private bool IsPage(HttpResponseMessage response)
        {
            var type = response.Content.Headers.ContentType?.MediaType?.ToLowerInvariant();
            if (type is not ("text/html" or "application/json" or "text/plain")) return false;
            var length = response.Content.Headers.ContentRange?.Length ?? response.Content.Headers.ContentLength;
            return _size == null || length != _size;
        }

        private static async Task ThrowFailureAsync(HttpResponseMessage response, StallGuard guard)
        {
            var status = (int)response.StatusCode;
            string body;
            try
            {
                body = await HttpTransport.ReadTextAsync(response, MaxErrorBytes, guard).ConfigureAwait(false);
            }
            catch (AppException)
            {
                body = ""; // Too long for an error message of the source.
            }

            PixeldrainFailure? failure = null;
            try
            {
                failure = PixeldrainResponse<PixeldrainErrorDto>.Parse(status, body).Failure;
            }
            catch (JsonException)
            {
                // Not an answer of the interface.
            }

            var detail = "pixeldrain download http=" + status + " value=" + failure?.Value + " message=" + failure?.Message;
            // Before the general mapping, which counts it as a limit of the whole network.
            if (failure != null && PixeldrainErrors.IsBusy(failure)) throw new AppException(ErrorCode.RateLimited, detail, new PixeldrainBusyException());
            // Success with a page instead of the file is how a limit can look as well.
            var code = failure == null ? ErrorCode.RateLimited : PixeldrainErrors.CodeFor(failure);
            if (code == ErrorCode.Network) throw new TransferException("HTTP Error " + status, canRetry: true);
            throw new AppException(code, detail);
        }

        private void Report(long total, bool last)
        {
            if (_onProgress == null) return;
            var now = _clock.Elapsed;
            if (!last && _reported != null && now - _reported < ProgressInterval) return;
            _reported = now;
            var speed = _speed.Add(now, Received);
            long? eta = speed > 0 ? (total - Received) / speed : null;
            _onProgress(new DownloadProgress(total == 0 ? 1 : (double)Received / total, speed, eta, Received, total));
        }

        private PartState? ReadState()
        {
            try
            {
                var state = JsonConvert.DeserializeObject<PartState>(File.ReadAllText(StatePath), JsonFormat.Settings);
                return state?.Size > 0 ? state : null;
            }
            catch (Exception e) when (e is FileNotFoundException or DirectoryNotFoundException or JsonException)
            {
                return null;
            }
        }

        private void WriteState(HttpResponseMessage response, long total)
        {
            var tag = response.Headers.ETag;
            var state = new PartState
            {
                Size = total,
                ETag = tag is { IsWeak: false } ? tag.Tag : null,
                LastModified = response.Content.Headers.LastModified,
            };
            AtomicFile.WriteAllText(StatePath, JsonConvert.SerializeObject(state, JsonFormat.Settings));
        }
    }
}
