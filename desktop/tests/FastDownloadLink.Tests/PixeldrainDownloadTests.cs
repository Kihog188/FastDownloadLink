using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using Xunit;

namespace FastDownloadLink.Tests;

public sealed class PixeldrainDownloadTests : IDisposable
{
    private const string FilePath = "api/file/Test0001";

    private readonly TestFolder _folder = new();
    private readonly LocalServer _server = new() { ETag = "\"v1\"" };
    private readonly byte[] _content = new byte[300_000];
    private DownloadProgress? _last;

    public PixeldrainDownloadTests()
    {
        new Random(2).NextBytes(_content);
        _server.Files[FilePath] = _content;
    }

    private string Work => _folder.Combine("mục 1");

    private string Part => Path.Combine(Work, "media.part");

    public void Dispose()
    {
        _server.Dispose();
        _folder.Dispose();
    }

    private async Task<string> Download(int retries = 0, long? size = 300_000, double stallSeconds = 30, CancellationToken token = default)
    {
        var delays = Enumerable.Repeat(TimeSpan.FromMilliseconds(1), retries).ToArray();
        using var downloader = new PixeldrainDownloader(_server.Root, TimeSpan.FromSeconds(stallSeconds), delays);
        return await downloader.DownloadAsync("Test0001", size, Work, progress => _last = progress, token);
    }

    private async Task<AppException> Fails(int retries = 0, long? size = 300_000, double stallSeconds = 30) =>
        await Assert.ThrowsAsync<AppException>(() => Download(retries, size, stallSeconds));

    private async Task LeavePart()
    {
        // The connection can be cut before anything has arrived.
        for (var attempt = 0; attempt < 10 && !(File.Exists(Part) && new FileInfo(Part).Length > 0); attempt++)
        {
            while (_server.Requests.TryDequeue(out _))
            {
            }

            _server.CutAfter.Enqueue(100_000);
            Assert.Equal(ErrorCode.Network, (await Fails()).Code);
        }

        Assert.InRange(new FileInfo(Part).Length, 1, 100_000);
    }

    [Fact]
    public async Task Whole_file_over_one_connection()
    {
        Assert.Equal(Part, await Download());
        Assert.Equal(_content, File.ReadAllBytes(Part));
        Assert.Equal(new[] { FilePath }, _server.Requests);
        Assert.Equal((1.0, 300_000L, 300_000L), (_last!.Fraction!.Value, _last.DownloadedBytes!.Value, _last.TotalBytes!.Value));

        await Download(); // Complete already: nothing is requested again.
        Assert.Single(_server.Requests);
    }

    [Fact]
    public async Task A_partial_file_is_continued()
    {
        await LeavePart();
        var length = new FileInfo(Part).Length;
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Part));
        Assert.Equal(FilePath + " bytes=" + length + "-", _server.Requests.Last());
    }

    [Theory]
    [InlineData("\"v2\"", 300_000)]
    [InlineData(null, 300_000)]
    [InlineData("\"v2\"", 1_000)]
    public async Task A_changed_source_starts_over(string? tag, int size)
    {
        await LeavePart();
        var other = new byte[size];
        new Random(3).NextBytes(other);
        _server.Files[FilePath] = other;
        _server.ETag = tag;
        await Download(size: size);
        Assert.Equal(other, File.ReadAllBytes(Part));
    }

    [Fact]
    public async Task A_part_longer_than_the_source_starts_over()
    {
        _server.ETag = null; // Nothing tells the versions apart, so the range itself is refused.
        await LeavePart();
        _server.Files[FilePath] = new byte[10];
        await Download(size: 10);
        Assert.Equal(new byte[10], File.ReadAllBytes(Part));
    }

    [Fact]
    public async Task A_part_without_its_description_is_not_trusted()
    {
        await LeavePart();
        File.Delete(Path.Combine(Work, "media.json"));
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Part));
        Assert.Equal(FilePath, _server.Requests.Last());
    }

    [Fact]
    public async Task Lost_connections_and_server_errors_are_tried_again()
    {
        _server.Say(FilePath, 503, "{\"success\":false,\"value\":\"internal\"}", times: 1);
        _server.CutAfter.Enqueue(100_000);
        await Download(retries: 2);
        Assert.Equal(_content, File.ReadAllBytes(Part));
        Assert.Equal(3, _server.Requests.Count);
    }

    [Fact]
    public async Task Attempts_after_a_lost_connection_are_limited()
    {
        _server.Say(FilePath, 502, "bad gateway", "text/html");
        Assert.NotEqual(ErrorCode.Unknown, (await Fails(retries: 2)).Code);
        Assert.InRange(_server.Requests.Count, 1, 3);
    }

    [Theory]
    [InlineData(403, "file_rate_limited_captcha_required", ErrorCode.FileLocked)]
    [InlineData(403, "hotlink_detected", ErrorCode.FileLocked)]
    [InlineData(403, "ip_download_limited_captcha_required", ErrorCode.RateLimited)]
    [InlineData(429, "transfer_limit_exceeded", ErrorCode.RateLimited)]
    [InlineData(403, "something_new", ErrorCode.RateLimited)]
    [InlineData(404, "not_found", ErrorCode.PrivateOrRemoved)]
    [InlineData(200, "ip_download_limited_captcha_required", ErrorCode.RateLimited)]
    public async Task Refusals_are_never_tried_again(int status, string value, ErrorCode expected)
    {
        _server.Say(FilePath, status, "{\"success\":false,\"value\":\"" + value + "\",\"message\":\"text\"}");
        var error = await Fails(retries: 3);
        Assert.Equal(expected, error.Code);
        Assert.False(error.InnerException is PixeldrainBusyException);
        Assert.Single(_server.Requests);
    }

    [Fact]
    public async Task Too_many_connections_is_not_a_limit()
    {
        _server.Say(FilePath, 429, "{\"success\":false,\"value\":\"max_concurrent_downloads\"}");
        Assert.IsType<PixeldrainBusyException>((await Fails(retries: 3)).InnerException);
        Assert.Single(_server.Requests);
    }

    [Theory]
    [InlineData("text/html", "<html>captcha</html>")]
    [InlineData("text/plain", "wait")]
    public async Task A_page_is_never_saved_as_the_file(string type, string body)
    {
        await LeavePart();
        var before = File.ReadAllBytes(Part);
        _server.Say(FilePath, 200, body, type);
        Assert.Equal(ErrorCode.RateLimited, (await Fails()).Code);
        Assert.Equal(before, File.ReadAllBytes(Part));
    }

    [Fact]
    public async Task Another_size_has_to_be_confirmed_by_the_source()
    {
        Assert.Equal(ErrorCode.Unknown, (await Fails(retries: 3, size: 299_999)).Code);
        _server.Files[FilePath + "/info"] = Encoding.UTF8.GetBytes("{\"id\":\"Test0001\",\"size\":300000}");
        await Download(size: 299_999);
        Assert.Equal(_content, File.ReadAllBytes(Part));
    }

    [Fact]
    public async Task Silence_is_a_timeout()
    {
        _server.Stall = true;
        Assert.Equal(ErrorCode.Timeout, (await Fails(stallSeconds: 1)).Code);
    }

    [Fact]
    public async Task Cancelling_is_immediate_and_keeps_the_part()
    {
        _server.Stall = true;
        using var cancel = new CancellationTokenSource();
        var download = Download(stallSeconds: 60, token: cancel.Token);
        await FakeTools.UntilAsync(() => _last != null);
        await Task.Delay(200);
        var elapsed = Stopwatch.StartNew();
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => download);
        Assert.True(elapsed.Elapsed < FakeTools.Within(1));
        _server.Stall = false;
        await Download();
        Assert.Equal(_content, File.ReadAllBytes(Part));
    }

    [Fact]
    public async Task Client_reads_files_lists_and_errors()
    {
        _server.Files["api/file/AbCd1234/info"] = Encoding.UTF8.GetBytes(SharedCases.Sample("pixeldrain-file-info.json"));
        _server.Files["api/list/ListId01"] = Encoding.UTF8.GetBytes(SharedCases.Sample("pixeldrain-list.json"));
        _server.Say("api/file/Gone0001/info", 404, "{\"success\":false,\"value\":\"not_found\"}");
        _server.Say("api/file/Page0001/info", 200, "<html></html>", "text/html");
        using var client = new PixeldrainClient(_server.Root, TimeSpan.FromSeconds(30));
        var file = await client.FileAsync("AbCd1234", default);
        Assert.Equal(("01.01 Sample clip (A)", "01.01 Sample clip (A).mp4"), (file.Title, file.FileName));
        Assert.Equal(3, ((LinkContent.FileList)await client.ListAsync("ListId01", default)).List.Items.Count);
        Assert.Equal(ErrorCode.PrivateOrRemoved, (await Assert.ThrowsAsync<AppException>(() => client.FileAsync("Gone0001", default))).Code);
        Assert.Equal(ErrorCode.Unknown, (await Assert.ThrowsAsync<AppException>(() => client.FileAsync("Page0001", default))).Code);
        using var impatient = new PixeldrainClient(_server.Root, TimeSpan.FromSeconds(1));
        _server.Stall = true;
        Assert.Equal(ErrorCode.Timeout, (await Assert.ThrowsAsync<AppException>(() => impatient.FileAsync("AbCd1234", default))).Code);
    }
}
