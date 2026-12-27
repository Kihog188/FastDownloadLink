using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using Xunit;

namespace FastDownloadLink.Tests;

public sealed class InfoJsonCacheTests : IDisposable
{
    private readonly TestFolder _folder = new();
    private readonly InfoJsonCache _cache;
    private DateTime _now = new(2026, 1, 2, 3, 4, 5, DateTimeKind.Utc);

    public InfoJsonCacheTests() => _cache = new InfoJsonCache(Directory_, () => _now);

    private string Directory_ => _folder.Combine("info");

    private string[] Names => Directory.GetFiles(Directory_).Select(path => Path.GetFileName(path)!).ToArray();

    public void Dispose() => _folder.Dispose();

    private static string Url(int n) => "https://example.com/watch?v=" + n;

    [Fact]
    public void Stored_info_is_found_for_exactly_the_same_url()
    {
        Assert.True(_cache.Put(Url(1), "{\"title\":\"Phim\"}"));
        Assert.Equal("{\"title\":\"Phim\"}", File.ReadAllText(_cache.FindFresh(Url(1))!));
        Assert.NotEqual(0xEF, File.ReadAllBytes(_cache.FindFresh(Url(1))!)[0]); // No byte order mark.
        Assert.Null(_cache.FindFresh(Url(2)));
        Assert.Null(_cache.FindFresh(Url(1) + "&t=30"));
    }

    [Theory]
    [Cultures]
    public void File_name_is_a_hash_of_the_url(string culture) => TestCultures.Run(culture, () =>
    {
        Assert.Equal("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", InfoJsonCache.KeyFor("abc"));
        _cache.Put("abc", "{}");
        Assert.Equal(new[] { InfoJsonCache.KeyFor("abc") + ".json" }, Names);
    });

    [Fact]
    public void Entry_is_usable_up_to_the_max_age_and_deleted_after_it()
    {
        _cache.Put(Url(1), "{}");
        _now += InfoJsonCache.MaxAge;
        var file = _cache.FindFresh(Url(1));
        Assert.NotNull(file);
        _now += TimeSpan.FromSeconds(1);
        Assert.Null(_cache.FindFresh(Url(1)));
        Assert.False(File.Exists(file));
    }

    [Fact]
    public void Entry_from_the_future_is_not_used()
    {
        _cache.Put(Url(1), "{}");
        _now -= TimeSpan.FromMinutes(1);
        Assert.Null(_cache.FindFresh(Url(1)));
    }

    [Fact]
    public void A_new_preview_replaces_the_entry_and_restarts_its_age()
    {
        _cache.Put(Url(1), "old");
        _now += InfoJsonCache.MaxAge - TimeSpan.FromSeconds(1);
        Assert.True(_cache.Put(Url(1), "new"));
        _now += InfoJsonCache.MaxAge - TimeSpan.FromSeconds(1);
        Assert.Equal("new", File.ReadAllText(_cache.FindFresh(Url(1))!));
    }

    [Fact]
    public void Oldest_entries_are_evicted_above_the_limit()
    {
        for (var n = 0; n < InfoJsonCache.MaxEntries + 2; n++)
        {
            _cache.Put(Url(n), "{}");
            _now += TimeSpan.FromSeconds(1);
        }

        Assert.Equal(InfoJsonCache.MaxEntries, Names.Length);
        Assert.Null(_cache.FindFresh(Url(0)));
        Assert.Null(_cache.FindFresh(Url(1)));
        Assert.NotNull(_cache.FindFresh(Url(2)));
        Assert.NotNull(_cache.FindFresh(Url(InfoJsonCache.MaxEntries + 1)));
    }

    [Fact]
    public void Sweep_removes_expired_entries_and_interrupted_writes_only()
    {
        _cache.Put(Url(1), "{}");
        _now += InfoJsonCache.MaxAge;
        _cache.Put(Url(2), "{}");
        File.WriteAllText(Path.Combine(Directory_, "half.json.tmp"), "{");
        _now += TimeSpan.FromSeconds(1);
        _cache.Sweep();
        Assert.Equal(new[] { InfoJsonCache.KeyFor(Url(2)) + ".json" }, Names);
    }

    [Fact]
    public void Remove_deletes_one_entry_and_clear_deletes_all()
    {
        for (var n = 0; n < 3; n++) _cache.Put(Url(n), "{}");
        _cache.Remove(Url(0));
        Assert.Null(_cache.FindFresh(Url(0)));
        Assert.NotNull(_cache.FindFresh(Url(1)));
        _cache.Clear();
        Assert.Empty(Names);
    }

    [Fact]
    public void Missing_directory_is_an_empty_cache()
    {
        Assert.Null(_cache.FindFresh(Url(1)));
        _cache.Sweep();
        _cache.Remove(Url(1));
        _cache.Clear();
    }

    [Fact]
    public void A_write_failure_is_reported_and_not_thrown()
    {
        File.WriteAllText(Directory_, "a file, not a directory");
        Assert.False(_cache.Put(Url(1), "{}"));
        File.Delete(Directory_);
        _cache.Put(Url(1), "old");
        using (File.Open(_cache.FindFresh(Url(1))!, FileMode.Open, FileAccess.Read, FileShare.Read)) Assert.False(_cache.Put(Url(1), "new"));
        Assert.Single(Names);
        Assert.Equal("old", File.ReadAllText(_cache.FindFresh(Url(1))!));
    }
}

public class CachedInfoFallbackTests
{
    private const string Saved = "saved.json";
    private readonly List<string?> _attempts = new();
    private readonly CancellationTokenSource _cancel = new();
    private int _discards;

    private Task<string> Run(string? cachedInfo, Func<string?, string> attempt) => CachedInfoFallback.RunAsync(
        cachedInfo,
        _ => _discards++,
        async file =>
        {
            _attempts.Add(file);
            await Task.Yield();
            return attempt(file);
        },
        _cancel.Token);

    private static AppException Failure(string stderr) => new(YtDlpErrorMapper.Map(stderr), stderr);

    private void AssertRuns(int discards, params string?[] attempts)
    {
        Assert.Equal(attempts, _attempts);
        Assert.Equal(discards, _discards);
    }

    [Fact]
    public async Task Saved_info_that_works_is_the_only_run()
    {
        Assert.Equal("ok", await Run(Saved, _ => "ok"));
        AssertRuns(0, Saved);
    }

    [Fact]
    public async Task Without_saved_info_a_failure_is_not_retried()
    {
        var error = Failure("ERROR: unable to download video data: HTTP Error 403: Forbidden");
        Assert.Same(error, await Assert.ThrowsAsync<AppException>(() => Run(null, _ => throw error)));
        AssertRuns(0, (string?)null);
    }

    [Theory]
    [InlineData("ERROR: unable to download video data: HTTP Error 403: Forbidden")]
    [InlineData("ERROR: unable to download video data: HTTP Error 404: Not Found")]
    [InlineData("ERROR: unable to download video data: HTTP Error 410: Gone")]
    [InlineData("ERROR: unable to download video data: HTTP Error 503: Service Unavailable")]
    [InlineData("ERROR: [generic] clip: Requested format is not available. Use --list-formats for a list of available formats")]
    [InlineData("json.decoder.JSONDecodeError: Expecting value: line 1 column 1 (char 0)")]
    [InlineData("FileNotFoundError: [Errno 2] No such file or directory: 'saved.json'")]
    [InlineData("KeyError: 'extractor'")]
    [InlineData("ERROR: ffmpeg exited with code 8")]
    public async Task Failures_that_stale_info_can_cause_run_once_more_from_the_url(string stderr)
    {
        Assert.Equal("ok", await Run(Saved, file => file == null ? "ok" : throw Failure(stderr)));
        AssertRuns(1, Saved, null);
    }

    [Fact]
    public async Task A_second_failure_is_surfaced_without_a_third_run()
    {
        var second = Failure("ERROR: Private video");
        var thrown = await Assert.ThrowsAsync<AppException>(
            () => Run(Saved, file => throw (file == null ? second : Failure("ERROR: HTTP Error 403: Forbidden"))));
        Assert.Same(second, thrown);
        AssertRuns(1, Saved, null);
    }

    [Fact]
    public async Task A_cancelled_download_is_not_retried_and_keeps_the_saved_info()
    {
        await Assert.ThrowsAsync<AppException>(() => Run(Saved, _ =>
        {
            _cancel.Cancel();
            throw new AppException(ErrorCode.Unknown, "ended");
        }));
        AssertRuns(0, Saved);
    }

    [Fact]
    public async Task Cancellation_passes_through()
    {
        await Assert.ThrowsAsync<OperationCanceledException>(() => Run(Saved, _ => throw new OperationCanceledException()));
        AssertRuns(0, Saved);
    }

    [Fact]
    public async Task No_space_left_is_not_retried()
    {
        await Assert.ThrowsAsync<AppException>(
            () => Run(Saved, _ => throw Failure("ERROR: unable to write data: [Errno 28] No space left on device")));
        AssertRuns(0, Saved);
    }

    [Theory]
    [InlineData("ERROR: Network is unreachable")]
    [InlineData("ERROR: Read timed out.")]
    public async Task Lost_connection_is_surfaced_at_once_but_the_next_retry_extracts_again(string stderr)
    {
        await Assert.ThrowsAsync<AppException>(() => Run(Saved, _ => throw Failure(stderr)));
        AssertRuns(1, Saved);
    }
}
