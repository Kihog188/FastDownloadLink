using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;
using FastDownloadLink.Core.Tools;
using Xunit;

namespace FastDownloadLink.Tests;

public sealed class DownloadQueueTests : IAsyncLifetime
{
    private QueueFixture _f = null!;

    public async Task InitializeAsync() => _f = await QueueFixture.StartedAsync();

    public Task DisposeAsync()
    {
        _f.Dispose();
        return Task.CompletedTask;
    }

    private Task<FakeDownload> Start(int number) => _f.Downloader.StartAsync(number);

    [Fact]
    public async Task Two_run_and_the_others_follow_in_order()
    {
        var ids = _f.Queue.Add(new[] { _f.Item("a"), _f.Item("b"), _f.Item("c"), _f.Item("d") });
        var second = await Start(2);
        await Task.Delay(50);
        Assert.Equal(2, _f.Downloader.All.Count);
        Assert.Equal(DownloadStatus.Queued, _f.Status(ids[2]));
        second.Finish();
        Assert.Equal("c", (await Start(3)).Item.Title);
        foreach (var download in _f.Downloader.All) download.Finish();
        (await Start(4)).Finish();
        await _f.IdleAsync();
        Assert.All(ids, id => Assert.Equal(DownloadStatus.Completed, _f.Status(id)));
        await FakeTools.UntilAsync(() => _f.AllEnded == 1);
    }

    [Fact]
    public async Task A_finished_file_is_saved_and_nothing_else_is_left()
    {
        var id = _f.Add("Phim");
        var download = await Start(1);
        Assert.StartsWith(Path.Combine(_f.Target, ".fastdl"), download.Directory, StringComparison.Ordinal);
        download.Report(new DownloadProgress(0.5, 10, 20, 50, 100));
        Assert.Equal(0.5, _f.Queue.ProgressOf(id)!.Fraction);
        download.Process();
        Assert.Equal(DownloadStatus.Processing, _f.Status(id));
        Assert.Null(_f.Queue.ProgressOf(id));
        download.Finish("12345");
        await _f.IdleAsync();
        var item = _f.Queue.Find(id)!;
        Assert.Equal((DownloadStatus.Completed, 5L), (item.Status, item.FileSizeBytes!.Value));
        Assert.Equal("12345", File.ReadAllText(item.FilePath!));
        Assert.Equal(new[] { item.FilePath! }, Directory.GetFileSystemEntries(_f.Target));
        Assert.Equal(new[] { item.EngineUrl }, _f.Downloader.Forgotten);
    }

    [Fact]
    public async Task Cancelling_deletes_the_files_and_a_retry_starts_over()
    {
        var id = _f.Add("a");
        var download = await Start(1);
        File.WriteAllText(Path.Combine(download.Directory, "media.part"), "part");
        var elapsed = Stopwatch.StartNew();
        await _f.Queue.CancelAsync(id);
        Assert.True(elapsed.Elapsed < FakeTools.Within(3));
        Assert.Equal(DownloadStatus.Canceled, _f.Status(id));
        Assert.False(Directory.Exists(Path.Combine(_f.Target, ".fastdl")));
        Assert.Equal(0, _f.AllEnded);

        await _f.Queue.RetryAsync(id);
        var again = await Start(2);
        Assert.Empty(Directory.GetFiles(again.Directory));
    }

    [Fact]
    public async Task Cancelling_counts_while_the_last_download_is_still_cleaning_up()
    {
        var id = _f.Add("a");
        var download = await Start(1);
        using (File.Open(Path.Combine(download.Directory, "held"), FileMode.Create, FileAccess.Write, FileShare.None))
        {
            download.Finish();
            await _f.UntilAsync(id, DownloadStatus.Completed);
            await _f.Queue.RetryAsync(id);
            Assert.False(_f.Queue.IsIdle); // The first job cannot delete its folder yet.
            _ = _f.Queue.CancelAsync(id);
            Assert.Equal(DownloadStatus.Canceled, _f.Status(id));
        }

        await _f.IdleAsync();
        Assert.Single(_f.Downloader.All);
        Assert.False(Directory.Exists(download.Directory));
    }

    [Fact]
    public async Task Cancelling_does_not_end_processes_on_the_calling_thread()
    {
        var id = _f.Add("a");
        var download = await Start(1);
        var caller = 0;
        var thread = new System.Threading.Thread(() =>
        {
            caller = System.Threading.Thread.CurrentThread.ManagedThreadId;
            _f.Queue.CancelAsync(id).Wait();
        });
        thread.Start();
        await FakeTools.UntilAsync(() => !thread.IsAlive);
        Assert.NotNull(download.CancelledOn);
        Assert.NotEqual(caller, download.CancelledOn);
    }

    [Fact]
    public async Task A_new_file_with_the_name_of_a_deleted_one_belongs_to_the_new_item()
    {
        var first = _f.Add("a");
        (await Start(1)).Finish("old");
        await _f.IdleAsync();
        var path = _f.Queue.Find(first)!.FilePath!;
        File.Delete(path);
        var second = _f.Add("a");
        (await Start(2)).Finish("new");
        await _f.IdleAsync();
        Assert.Equal(path, _f.Queue.Find(second)!.FilePath);
        Assert.False(await _f.Library.CheckFileAsync(first));
        _f.Queue.SetFileMissing(new[] { new KeyValuePair<long, bool>(first, false) }); // A look from before the change.
        Assert.True(_f.Queue.Find(first)!.FileMissing);
        await _f.Library.DeleteAsync(first, withFile: true);
        Assert.Equal("new", File.ReadAllText(path));
        Assert.True(await _f.Library.CheckFileAsync(second));
    }

    /// <summary>A list on disk with one interrupted item that has a partial file.</summary>
    private async Task<string> InterruptedAsync()
    {
        _f.Add("a");
        var part = Path.Combine((await Start(1)).Directory, "media.part");
        File.WriteAllText(part, "part");
        await _f.Queue.StopAsync(TimeSpan.FromSeconds(5));
        return part;
    }

    [Fact]
    public async Task A_list_that_stays_held_is_not_touched_and_nothing_is_swept()
    {
        var part = await InterruptedAsync();
        var saved = FakeTools.ReadShared(_f.ListPath);
        var files = Directory.GetFiles(_f.Folder.Combine("data"), "downloads*");
        using (File.Open(_f.ListPath, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        {
            var held = new QueueFixture(_f.Folder, loadWait: TimeSpan.Zero);
            await held.Queue.LoadAsync();
            await held.Queue.Sweeping;
            Assert.True(held.Queue.IsLocked);
            held.Queue.Start();
            held.Add("b");
            (await held.Downloader.StartAsync(1)).Finish();
            await held.IdleAsync();
            await held.Queue.StopAsync(TimeSpan.FromSeconds(5));
            held.Queue.Dispose();
        }

        Assert.Equal(saved, FakeTools.ReadShared(_f.ListPath));
        Assert.Equal(files, Directory.GetFiles(_f.Folder.Combine("data"), "downloads*"));
        Assert.True(File.Exists(part));
        using var next = new QueueFixture(_f.Folder);
        await next.Queue.LoadAsync();
        await next.Queue.Sweeping;
        Assert.False(next.Queue.IsLocked);
        Assert.Equal("a", next.Queue.Snapshot().Single().Title);
        Assert.True(File.Exists(part));
    }

    [Theory]
    [InlineData("damaged")]
    [InlineData("left out")]
    [InlineData("renamed")]
    [InlineData("only the backup")]
    public async Task Nothing_is_swept_when_the_list_is_not_complete(string how)
    {
        var part = await InterruptedAsync();
        var text = FakeTools.ReadShared(_f.ListPath);
        if (how == "only the backup")
        {
            File.Delete(_f.ListPath);
            File.WriteAllText(_f.ListPath + ".bak", "{\"schemaVersion\":1,\"nextId\":1,\"items\":[]}");
            using var old = new QueueFixture(_f.Folder);
            await old.Queue.LoadAsync();
            await old.Queue.Sweeping;
            Assert.True(File.Exists(part));
            return;
        }

        File.Delete(_f.ListPath + ".bak");
        File.WriteAllText(_f.ListPath, how switch
        {
            "damaged" => "{",
            "left out" => text.Replace("\"Interrupted\"", "\"FromTheFuture\""),
            _ => text.Replace(Path.GetFileName(Path.GetDirectoryName(part)), @"..\\.."),
        });
        using var next = new QueueFixture(_f.Folder);
        await next.Queue.LoadAsync();
        await next.Queue.Sweeping;
        Assert.True(File.Exists(part));
        Assert.Equal(how == "renamed" ? 1 : 0, next.Queue.Snapshot().Count);
        Assert.All(next.Queue.Snapshot(), item => Assert.True(WorkDirectory.IsName(item.WorkName)));
    }

    [Fact]
    public async Task A_slow_folder_does_not_delay_the_list()
    {
        var part = await InterruptedAsync();
        var unused = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(part))!, WorkDirectory.NewName(_f.Folder.Combine("data")));
        Directory.CreateDirectory(unused);
        using var next = new QueueFixture(_f.Folder, holdSweep: true);
        var loading = next.Queue.LoadAsync();
        await FakeTools.UntilAsync(() => loading.IsCompleted);
        next.Queue.Start();
        next.Add("b");
        (await next.Downloader.StartAsync(1)).Finish();
        await next.IdleAsync();
        Assert.True(Directory.Exists(unused));
        next.SweepAllowed.SetResult(true);
        await next.Queue.Sweeping;
        Assert.False(Directory.Exists(unused));
        Assert.True(File.Exists(part));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task Files_of_a_stopped_item_are_deleted_on_another_thread(bool remove)
    {
        var id = _f.Add("a");
        (await Start(1)).Fail(ErrorCode.ExtractorError);
        await _f.IdleAsync();
        if (!remove)
        {
            _f.Downloader.Allows = _ => false;
            await _f.Queue.RetryAsync(id); // Waits, with partial files.
        }

        var caller = 0;
        var thread = new System.Threading.Thread(() =>
        {
            caller = System.Threading.Thread.CurrentThread.ManagedThreadId;
            (remove ? _f.Queue.RemoveAsync(id) : _f.Queue.CancelAsync(id)).Wait();
        });
        thread.Start();
        await FakeTools.UntilAsync(() => !thread.IsAlive);
        Assert.NotNull(_f.DeletedOn);
        Assert.NotEqual(caller, _f.DeletedOn);
        Assert.False(Directory.Exists(Path.Combine(_f.Target, ".fastdl")));
    }

    [Fact]
    public async Task Deleting_the_files_of_a_cancelled_item_does_not_touch_the_next_attempt()
    {
        var id = _f.Add("a");
        var first = await Start(1);
        File.WriteAllText(Path.Combine(first.Directory, "media.part"), "old");
        first.Fail(ErrorCode.ExtractorError);
        await _f.IdleAsync();
        _f.Downloader.Allows = _ => false;
        await _f.Queue.RetryAsync(id);
        var hold = _f.HoldDelete = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var cancelling = _f.Queue.CancelAsync(id);
        Assert.Single(_f.Downloader.Forgotten); // Not later, when it would belong to the next attempt.
        _f.Downloader.Allows = _ => true;
        await _f.Queue.RetryAsync(id);
        var second = await Start(2);
        Assert.Empty(Directory.GetFiles(second.Directory));
        var part = Path.Combine(second.Directory, "media.part");
        File.WriteAllText(part, "new");
        hold.SetResult(true);
        await cancelling;
        Assert.Equal("new", File.ReadAllText(part));
        Assert.False(Directory.Exists(first.Directory));
        second.Finish();
        await _f.UntilAsync(id, DownloadStatus.Completed);
    }

    [Fact]
    public async Task A_folder_that_cannot_exist_does_not_take_a_slot_forever()
    {
        var item = _f.Item("a");
        item.DownloadFolder = "D:\\a|b";
        var id = _f.Queue.Add(new[] { item }).Single();
        await _f.UntilAsync(id, DownloadStatus.Failed);
        await _f.IdleAsync();
        Assert.Equal(ErrorCode.StoragePermissionDenied, _f.Queue.Find(id)!.ErrorCode);
        await _f.Queue.RemoveAsync(id);
        Assert.Null(_f.Queue.Find(id));
    }

    [Fact]
    public async Task Partial_files_left_in_an_unusable_folder_are_deleted_when_it_is_back()
    {
        var folder = _f.Folder.Combine("unusable");
        var away = _f.Folder.Combine("away");
        var item = _f.Item("a");
        item.DownloadFolder = folder;
        var id = _f.Queue.Add(new[] { item }).Single();
        var download = await Start(1);
        File.WriteAllText(Path.Combine(download.Directory, "media.part"), "part");
        download.Fail(ErrorCode.Unknown);
        await _f.IdleAsync();
        Directory.Move(folder, away);
        File.WriteAllText(folder, ""); // Nothing can be written there now.
        await _f.Queue.RetryAsync(id);
        var second = await Start(2);
        Assert.StartsWith(_f.Target, second.Directory, StringComparison.Ordinal);
        second.Finish();
        await _f.IdleAsync();
        await _f.Queue.StopAsync(TimeSpan.FromSeconds(5));

        bool IsRemembered() => FakeTools.ReadShared(_f.ListPath).IndexOf("unusable", StringComparison.Ordinal) >= 0;

        async Task LoadAgainAsync(Func<bool> until)
        {
            var next = new QueueFixture(_f.Folder);
            await next.Queue.LoadAsync();
            await FakeTools.UntilAsync(until);
            await next.Queue.StopAsync(TimeSpan.FromSeconds(5));
            next.Queue.Dispose();
        }

        await LoadAgainAsync(() => true);
        Assert.True(IsRemembered());
        File.Delete(folder);
        Directory.Move(away, folder);
        await LoadAgainAsync(() => Directory.GetFileSystemEntries(folder).Length == 0 && !IsRemembered());
    }

    [Fact]
    public async Task Cancelling_a_waiting_item_never_starts_it()
    {
        var ids = _f.Queue.Add(new[] { _f.Item("a"), _f.Item("b"), _f.Item("c") });
        await Start(2);
        await _f.Queue.CancelAsync(ids[2]);
        foreach (var download in _f.Downloader.All) download.Finish();
        await _f.IdleAsync();
        Assert.Equal(DownloadStatus.Canceled, _f.Status(ids[2]));
        Assert.Equal(2, _f.Downloader.All.Count);
    }

    [Fact]
    public async Task A_failed_item_continues_for_a_week()
    {
        var id = _f.Add("a");
        var download = await Start(1);
        File.WriteAllText(Path.Combine(download.Directory, "media.part"), "part");
        download.Fail(ErrorCode.ExtractorError);
        await _f.IdleAsync();
        Assert.Equal(ErrorCode.ExtractorError, _f.Queue.Find(id)!.ErrorCode);
        Assert.Contains("ExtractorError", FakeTools.ReadShared(_f.LogPath), StringComparison.Ordinal);
        await FakeTools.UntilAsync(() => _f.AllEnded == 1);

        _f.Now += TimeSpan.FromDays(6);
        await _f.Queue.RetryAsync(id);
        var second = await Start(2);
        Assert.Null(_f.Queue.Find(id)!.ErrorCode);
        Assert.True(File.Exists(Path.Combine(second.Directory, "media.part")));
        second.Fail(ErrorCode.ExtractorError);
        await _f.IdleAsync();
        _f.Now += TimeSpan.FromDays(8);
        await _f.Queue.RetryAsync(id);
        Assert.Empty(Directory.GetFiles((await Start(3)).Directory));
    }

    [Fact]
    public async Task Removing_a_failed_item_deletes_its_files()
    {
        var id = _f.Add("a");
        var download = await Start(1);
        await _f.Queue.RemoveAsync(id); // Not while it is running.
        Assert.NotNull(_f.Queue.Find(id));
        download.Fail(ErrorCode.Unknown);
        await _f.IdleAsync();
        await _f.Queue.RemoveAsync(id);
        Assert.Null(_f.Queue.Find(id));
        Assert.False(Directory.Exists(Path.Combine(_f.Target, ".fastdl")));
    }

    [Fact]
    public async Task Closing_interrupts_and_the_next_start_continues()
    {
        var ids = _f.Queue.Add(new[] { _f.Item("a"), _f.Item("b"), _f.Item("c") });
        await Start(2);
        File.WriteAllText(Path.Combine((await _f.Downloader.StartAsync("a")).Directory, "media.part"), "part");
        Assert.True(await _f.Queue.StopAsync(TimeSpan.FromSeconds(2)));
        Assert.Equal(DownloadStatus.Interrupted, _f.Status(ids[0]));

        using var next = new QueueFixture(_f.Folder);
        await next.Queue.LoadAsync();
        next.Queue.Start();
        Assert.Equal("c", (await next.Downloader.StartAsync(1)).Item.Title); // Only this one starts by itself.
        await next.Queue.RetryAsync(ids[0]);
        var again = await next.Downloader.StartAsync(2);
        Assert.Equal("part", File.ReadAllText(Path.Combine(again.Directory, "media.part")));
        Assert.Equal(4, next.Add("d"));
    }

    [Fact]
    public async Task Items_running_at_a_crash_are_interrupted()
    {
        var id = _f.Add("a");
        await Start(1);
        _f.Store.Schedule();
        _f.Store.Flush();
        var copy = new TestFolder();
        Directory.CreateDirectory(copy.Combine("data"));
        File.Copy(_f.Folder.Combine("data", "downloads.json"), copy.Combine("data", "downloads.json"));
        using var next = new QueueFixture(copy);
        await next.Queue.LoadAsync();
        Assert.Equal(DownloadStatus.Interrupted, next.Status(id));
    }

    [Fact]
    public async Task A_limit_holds_back_the_source_until_it_is_retried()
    {
        var a = _f.Add("a", Platform.Pixeldrain);
        var b = _f.Add("b", Platform.Pixeldrain);
        var c = _f.Add("c", Platform.Pixeldrain);
        var d = _f.Add("d");
        (await Start(2)).Fail(ErrorCode.RateLimited);
        Assert.Equal("d", (await Start(3)).Item.Title);
        (await Start(1)).Fail(ErrorCode.FileLocked);
        await Task.Delay(50);
        Assert.Equal(DownloadStatus.Queued, _f.Status(c));
        var limited = _f.Queue.Snapshot().Single(item => item.ErrorCode == ErrorCode.RateLimited).Id;
        await _f.Queue.RetryAsync(limited);
        await Start(4);
        Assert.Equal(DownloadStatus.Failed, _f.Status(limited == a ? b : a)); // The locked file only retries itself.
        Assert.Equal(DownloadStatus.Downloading, _f.Status(d));
    }

    [Fact]
    public async Task A_busy_source_puts_the_item_back_until_another_one_ends()
    {
        var a = _f.Add("a", Platform.Pixeldrain);
        await Start(1);
        var b = _f.Add("b", Platform.Pixeldrain);
        (await Start(2)).Fail(ErrorCode.RateLimited, new PixeldrainBusyException());
        await _f.UntilAsync(b, DownloadStatus.Queued);
        await Task.Delay(50);
        Assert.Equal(2, _f.Downloader.All.Count);
        _f.Downloader.All[0].Finish();
        await _f.UntilAsync(a, DownloadStatus.Completed);

        // Alone there is nothing to wait for.
        (await Start(3)).Fail(ErrorCode.RateLimited, new PixeldrainBusyException());
        await _f.UntilAsync(b, DownloadStatus.Failed);
        Assert.Equal(ErrorCode.RateLimited, _f.Queue.Find(b)!.ErrorCode);
    }

    [Fact]
    public async Task Items_wait_for_missing_programs()
    {
        _f.Downloader.Allows = item => item.Platform == Platform.Pixeldrain;
        var a = _f.Add("a");
        _f.Add("b", Platform.Pixeldrain);
        Assert.Equal("b", (await Start(1)).Item.Title);
        _f.Downloader.Allows = _ => true;
        _f.Queue.Pump();
        var download = await Start(2);
        _f.Downloader.Allows = _ => false;
        download.Fail(ErrorCode.Unknown, new ToolsUnavailableException());
        await _f.UntilAsync(a, DownloadStatus.Queued);
    }

    [Fact]
    public async Task Connections_lost_during_sleep_are_continued()
    {
        var id = _f.Add("a");
        (await Start(1)).Fail(ErrorCode.Network);
        _f.Queue.NotifyResumed(); // The error can be first.
        (await Start(2)).Fail(ErrorCode.Timeout);
        (await Start(3)).Finish();
        await _f.UntilAsync(id, DownloadStatus.Completed);
    }

    [Fact]
    public async Task A_connection_error_without_sleep_fails()
    {
        var id = _f.Add("a");
        (await Start(1)).Fail(ErrorCode.Network);
        await _f.UntilAsync(id, DownloadStatus.Failed);
        Assert.Single(_f.Downloader.All);
    }

    [Fact]
    public async Task An_unusable_folder_fails_and_a_retry_uses_the_current_one()
    {
        var blocked = _f.Folder.Combine("blocked");
        File.WriteAllText(blocked, "");
        var item = _f.Item("a");
        item.DownloadFolder = blocked;
        var id = _f.Queue.Add(new[] { item }).Single();
        await _f.UntilAsync(id, DownloadStatus.Failed);
        Assert.Equal(ErrorCode.StoragePermissionDenied, _f.Queue.Find(id)!.ErrorCode);
        Assert.Empty(_f.Downloader.All);
        await _f.IdleAsync();
        await _f.Queue.RetryAsync(id);
        (await Start(1)).Finish();
        await _f.UntilAsync(id, DownloadStatus.Completed);
        Assert.StartsWith(_f.Target, _f.Queue.Find(id)!.FilePath!, StringComparison.Ordinal);
    }

    [Fact]
    public async Task Library_finds_duplicates_and_missing_files()
    {
        var info = Info("a");
        var choice = new FormatChoice.Video(720);
        Assert.Null(_f.Library.FindDuplicate(info, choice));
        var id = _f.Add("a");
        (await Start(1)).Finish();
        await _f.UntilAsync(id, DownloadStatus.Completed);
        Assert.Equal(id, _f.Library.FindDuplicate(info, choice)!.Id);
        Assert.Null(_f.Library.FindDuplicate(info, new FormatChoice.Video(360)));
        Assert.Equal(new[] { "a" }, _f.Library.DownloadedIds("YouTube"));

        File.Delete(_f.Queue.Find(id)!.FilePath!);
        Assert.Null(_f.Library.FindDuplicate(info, choice));
        await _f.Library.RefreshMissingAsync();
        Assert.True(_f.Queue.Find(id)!.FileMissing);
        Assert.Empty(_f.Library.DownloadedIds("YouTube"));
        Assert.False(await _f.Library.CheckFileAsync(id));
        await _f.Queue.RetryAsync(id);
        (await Start(2)).Finish();
        await _f.UntilAsync(id, DownloadStatus.Completed);
        Assert.False(_f.Queue.Find(id)!.FileMissing);
    }

    [Fact]
    public async Task Deleting_from_the_history()
    {
        var first = _f.Add("a");
        var second = _f.Add("b");
        (await Start(1)).Finish();
        (await Start(2)).Finish();
        await _f.IdleAsync();
        var path = _f.Queue.Find(first)!.FilePath!;
        Assert.Equal(DeleteResult.Deleted, await _f.Library.DeleteAsync(first, withFile: false));
        Assert.True(File.Exists(path));
        path = _f.Queue.Find(second)!.FilePath!;
        _f.InUse = true;
        Assert.Equal(DeleteResult.InUse, await _f.Library.DeleteAsync(second, withFile: true));
        Assert.NotNull(_f.Queue.Find(second));
        _f.InUse = false;
        await _f.Library.DeleteAsync(second, withFile: true);
        Assert.False(File.Exists(path));
        Assert.Null(_f.Queue.Find(second));
    }

    private static MediaInfo Info(string id, long? size = null, string? archive = null, bool direct = false) => new(
        id, "YouTube", "https://example.com/" + id, Platform.YouTube, id, null, null, null, Array.Empty<MediaFormat>(), direct, size, archiveType: archive);

    private static LinkParseResult.Valid Link() => (LinkParseResult.Valid)LinkParser.Parse("https://example.com/v?utm_source=x", fromShare: false);

    [Fact]
    public void Adding_from_a_preview()
    {
        _f.Settings.Update(settings => settings.VideoContainer = VideoContainer.Mkv);
        var choice = new FormatChoice.Video(480);
        Assert.Equal(EnqueueStatus.Added, _f.Enqueue.Add(Info("a"), Link(), choice, 100, force: false).Status);
        var item = _f.Queue.Snapshot().Single();
        Assert.Equal((Link().SourceUrl, Link().NormalizedUrl), (item.SourceUrl, item.EngineUrl));
        Assert.Equal((VideoContainer.Mkv, _f.Target, 100L), (item.VideoContainer, item.DownloadFolder, item.TotalBytes!.Value));
        Assert.Equal<FormatChoice>(choice, _f.Settings.Current.LastChoice);
        _f.Enqueue.Add(Info("b", archive: "ZIP"), Link(), FormatChoice.Original, null, force: false);
        _f.Enqueue.AddFiles(new[] { Info("c"), Info("d") });
        Assert.Equal<FormatChoice>(choice, _f.Settings.Current.LastChoice);
        Assert.Equal(new[] { "a", "b", "c", "d" }, _f.Queue.Snapshot().Select(entry => entry.Title));
    }

    [Theory]
    [InlineData(1_000_000_000L, "original", 1_200_000_000L, true)]
    [InlineData(1_000_000_000L, "original", 1_199_999_999L, false)]
    [InlineData(1_000_000_000L, "720", 2_200_000_000L, true)]
    [InlineData(1_000_000_000L, "720", 2_199_999_999L, false)]
    public void Space_is_checked_before_adding(long size, string choice, long free, bool fits)
    {
        _f.FreeBytes = free;
        var format = choice == "720" ? new FormatChoice.Video(720) : FormatChoice.Original;
        Assert.Equal(fits ? EnqueueStatus.Added : EnqueueStatus.NotEnoughSpace, _f.Enqueue.Add(Info("a"), Link(), format, size, force: false).Status);
        Assert.Equal(fits ? 1 : 0, _f.Queue.Snapshot().Count);
    }

    [Fact]
    public void Space_of_lists_unknown_sizes_and_sound_of_a_file()
    {
        _f.FreeBytes = 1_000_000_000;
        var files = new List<MediaInfo> { Info("a", 400_000_000), Info("b", 400_000_001) };
        Assert.Equal(EnqueueStatus.NotEnoughSpace, _f.Enqueue.AddFiles(files).Status);
        Assert.Empty(_f.Queue.Snapshot());
        Assert.Equal(EnqueueStatus.Added, _f.Enqueue.Add(Info("c"), Link(), FormatChoice.Original, null, force: false).Status);
        // All of the file is needed for its sound.
        Assert.Equal(2000, EnqueueService.RequiredBytes(Info("d", 1000, direct: true), new FormatChoice.Audio(AudioContainer.M4a), 10));
    }
}
