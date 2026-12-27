using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Globalization;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading.Tasks;

namespace FastDownloadLink.Tests;

/// <summary>HTTP server on this machine that serves byte arrays with range support and can misbehave on request.</summary>
internal sealed class LocalServer : IDisposable
{
    private readonly HttpListener _listener;

    public LocalServer()
    {
        (_listener, Root) = Listen();
        _ = AcceptAsync();
    }

    /// <summary>Another program can take a free port before it is used here, so a refused one is replaced.</summary>
    private static (HttpListener Listener, Uri Root) Listen()
    {
        for (var attempt = 1; ; attempt++)
        {
            var probe = new TcpListener(IPAddress.Loopback, 0);
            probe.Start();
            var port = ((IPEndPoint)probe.LocalEndpoint).Port;
            probe.Stop();
            var root = new Uri("http://localhost:" + port.ToString(CultureInfo.InvariantCulture) + "/");
            var listener = new HttpListener { IgnoreWriteExceptions = true };
            listener.Prefixes.Add(root.AbsoluteUri);
            try
            {
                listener.Start();
                return (listener, root);
            }
            catch (HttpListenerException) when (attempt < 10)
            {
                listener.Close();
            }
        }
    }

    public Uri Root { get; }

    public ConcurrentDictionary<string, byte[]> Files { get; } = new();

    public ConcurrentDictionary<string, string> Redirects { get; } = new();

    /// <summary>"path" or "path range" of each request.</summary>
    public ConcurrentQueue<string> Requests { get; } = new();

    /// <summary>Closes the connection after this many bytes, once per entry.</summary>
    public ConcurrentQueue<int> CutAfter { get; } = new();

    /// <summary>Sends half of the content and then nothing more, without closing the connection.</summary>
    public bool Stall { get; set; }

    public bool IgnoreRange { get; set; }

    /// <summary>Sent with every file, and compared when a client only wants to continue the same version.</summary>
    public string? ETag { get; set; }

    /// <summary>Sent before the file of the same path.</summary>
    public ConcurrentDictionary<string, ConcurrentQueue<Answer>> Answers { get; } = new();

    public void Say(string path, int status, string body, string type = "application/json", int times = int.MaxValue) =>
        Answers.GetOrAdd(path, _ => new ConcurrentQueue<Answer>()).Enqueue(new Answer(status, type, body, times));

    public Uri Url(string path) => new(Root, path);

    public void Dispose() => _listener.Close();

    private async Task AcceptAsync()
    {
        while (_listener.IsListening)
        {
            HttpListenerContext context;
            try
            {
                context = await _listener.GetContextAsync().ConfigureAwait(false);
            }
            catch (Exception e) when (e is HttpListenerException or ObjectDisposedException or InvalidOperationException)
            {
                return;
            }

            _ = Task.Run(() => AnswerAsync(context));
        }
    }

    private async Task AnswerAsync(HttpListenerContext context)
    {
        var path = context.Request.Url.AbsolutePath.TrimStart('/');
        var range = context.Request.Headers["Range"];
        Requests.Enqueue(range == null ? path : path + " " + range);
        var response = context.Response;
        try
        {
            if (Redirects.TryGetValue(path, out var target))
            {
                response.StatusCode = 302;
                response.RedirectLocation = target;
                response.Close();
                return;
            }

            if (Answers.TryGetValue(path, out var answers) && answers.TryPeek(out var answer))
            {
                if (--answer.Times <= 0) answers.TryDequeue(out _);
                var bytes = Encoding.UTF8.GetBytes(answer.Body);
                response.StatusCode = answer.Status;
                response.ContentType = answer.Type;
                response.ContentLength64 = bytes.Length;
                await response.OutputStream.WriteAsync(bytes, 0, bytes.Length).ConfigureAwait(false);
                response.Close();
                return;
            }

            if (!Files.TryGetValue(path, out var content))
            {
                response.StatusCode = 404;
                response.Close();
                return;
            }

            var start = 0;
            if (ETag != null) response.Headers["ETag"] = ETag;
            var sameVersion = context.Request.Headers["If-Range"] is not { } version || version == ETag;
            if (range != null && !IgnoreRange && sameVersion)
            {
                start = int.Parse(range.Substring("bytes=".Length).TrimEnd('-'), CultureInfo.InvariantCulture);
                if (start >= content.Length)
                {
                    response.StatusCode = 416;
                    response.Close();
                    return;
                }

                response.StatusCode = 206;
                response.Headers["Content-Range"] = FormattableString.Invariant($"bytes {start}-{content.Length - 1}/{content.Length}");
            }

            var count = content.Length - start;
            response.ContentLength64 = count;
            var cut = CutAfter.TryDequeue(out var limit) ? limit : (int?)null;
            await response.OutputStream.WriteAsync(content, start, Stall ? count / 2 : Math.Min(count, cut ?? count)).ConfigureAwait(false);
            await response.OutputStream.FlushAsync().ConfigureAwait(false);
            if (Stall) return;
            if (cut < count)
            {
                // Aborting discards what the client has not read yet.
                await Task.Delay(300).ConfigureAwait(false);
                response.Abort();
                return;
            }

            response.Close();
        }
        catch (Exception e) when (e is HttpListenerException or ObjectDisposedException or InvalidOperationException)
        {
            // The client went away.
        }
    }

    internal sealed class Answer
    {
        public Answer(int status, string type, string body, int times)
        {
            Status = status;
            Type = type;
            Body = body;
            Times = times;
        }

        public int Status { get; }

        public string Type { get; }

        public string Body { get; }

        public int Times { get; set; }
    }
}
