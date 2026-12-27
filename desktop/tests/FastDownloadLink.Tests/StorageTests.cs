using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using Microsoft.Win32.SafeHandles;
using Xunit;

namespace FastDownloadLink.Tests;

public sealed class StorageTests : IDisposable
{
    private readonly TestFolder _folder = new();

    private string File1 => _folder.Combine("data", "x.json");

    public void Dispose() => _folder.Dispose();

    [Theory]
    [Cultures]
    public void Settings_are_kept(string culture) => TestCultures.Run(culture, () =>
    {
        var store = new SettingsStore(File1);
        Assert.Equal(AppPaths.DefaultDownloadFolder(), store.DownloadFolder);
        Assert.True(store.Update(settings =>
        {
            settings.Language = AppLanguage.English;
            settings.VideoContainer = VideoContainer.Mkv;
            settings.DownloadFolder = @"D:\Phim ảnh";
            settings.LastChoice = new FormatChoice.Video(720);
            settings.Window = new WindowPlacement { Left = -1.5, Width = 800.25 };
        }));
        store.Current.DownloadFolder = "changed copy";

        var read = new SettingsStore(File1);
        Assert.Equal(@"D:\Phim ảnh", read.DownloadFolder);
        Assert.Equal((AppLanguage.English, VideoContainer.Mkv), (read.Current.Language, read.Current.VideoContainer));
        Assert.Equal<FormatChoice>(new FormatChoice.Video(720), read.Current.LastChoice);
        Assert.Equal((-1.5, 800.25), (read.Current.Window!.Left, read.Current.Window.Width));
    });

    [Fact]
    public void Every_choice_survives_saving()
    {
        foreach (var choice in new[]
        {
            FormatChoice.Original, new FormatChoice.Video(1080), new FormatChoice.Audio(AudioContainer.M4a), new FormatChoice.Audio(AudioContainer.Mp3),
        })
        {
            new SettingsStore(File1).Update(settings => settings.LastChoice = choice);
            Assert.Equal(choice, new SettingsStore(File1).Current.LastChoice);
        }
    }

    [Theory]
    [InlineData("")]
    [InlineData("{ \"language\"")]
    [InlineData("\0\0\0\0")]
    [InlineData("{\"LastChoice\":\"video:abc\"}")]
    public void A_damaged_file_is_set_aside_and_the_backup_is_used(string text)
    {
        var store = new SettingsStore(File1);
        store.Update(settings => settings.DownloadFolder = "first");
        store.Update(settings => settings.DownloadFolder = "second");
        File.WriteAllText(File1, text);
        Assert.Equal("first", new SettingsStore(File1).DownloadFolder);
        Assert.Equal(text, File.ReadAllText(File1 + ".unreadable"));
    }

    [Fact]
    public void Downloads_are_kept_and_a_damaged_entry_only_loses_itself()
    {
        var items = new List<DownloadItem>
        {
            new() { Id = 4, Title = "Một", Choice = new FormatChoice.Audio(AudioContainer.Mp3), Status = DownloadStatus.Completed, CompletedAt = DateTimeOffset.UtcNow },
            new() { Id = 7, Title = "Hai", Status = DownloadStatus.Failed, ErrorCode = ErrorCode.Network },
        };
        using (var store = new DownloadStore(File1))
        {
            Assert.Empty(store.Load(() => new DownloadDocument { NextId = 5, Items = items }).Items);
            store.Schedule();
        }

        var text = File.ReadAllText(File1);
        Assert.Contains("\"audio:mp3\"", text, StringComparison.Ordinal);
        using (var store = new DownloadStore(File1))
        {
            var read = store.Load(() => new DownloadDocument());
            Assert.Equal(8, read.NextId); // Never the id of an existing item.
            Assert.Equal(new[] { "Một", "Hai" }, read.Items.Select(item => item.Title));
            Assert.Equal(items[0].CompletedAt, read.Items[0].CompletedAt);
        }

        File.WriteAllText(File1, text.Replace("\"Network\"", "\"FromTheFuture\""));
        using (var store = new DownloadStore(File1)) Assert.Equal(4, store.Load(() => new DownloadDocument()).Items.Single().Id);
    }

    [Fact]
    public void Downloads_of_a_newer_version_are_not_overwritten()
    {
        Directory.CreateDirectory(_folder.Combine("data"));
        File.WriteAllText(File1, "{\"schemaVersion\":2,\"items\":[]}");
        using (var store = new DownloadStore(File1))
        {
            Assert.Empty(store.Load(() => new DownloadDocument()).Items);
            store.Schedule();
        }

        Assert.Contains("2", File.ReadAllText(File1 + ".unreadable"), StringComparison.Ordinal);
    }

    [Fact]
    public void Nothing_is_written_before_the_saved_list_was_taken_over()
    {
        const string Saved = "{\"schemaVersion\":1,\"nextId\":3,\"items\":[]}";
        Directory.CreateDirectory(_folder.Combine("data"));
        File.WriteAllText(File1, Saved);
        using (var store = new DownloadStore(File1))
        {
            store.Load(() => new DownloadDocument { NextId = 9 }, document =>
            {
                Assert.Equal(3, document.NextId);
                store.Schedule();
                store.Flush();
                Assert.Equal(Saved, File.ReadAllText(File1));
            });
            store.Schedule();
        }

        Assert.Contains("9", File.ReadAllText(File1), StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("\"schemaVersion\":99999999999,\"nextId\":3")]
    [InlineData("\"schemaVersion\":99999999999999999999999,\"nextId\":3")]
    [InlineData("\"schemaVersion\":1,\"nextId\":99999999999999999999999")]
    public void Numbers_that_are_too_large_are_damage(string numbers)
    {
        Directory.CreateDirectory(_folder.Combine("data"));
        File.WriteAllText(File1, "{" + numbers + ",\"items\":[]}");
        using var store = new DownloadStore(File1);
        var document = store.Load(() => new DownloadDocument());
        Assert.Equal((false, 1L), (document.IsComplete, document.NextId));
        Assert.True(File.Exists(File1 + ".unreadable"));
    }

    [Fact]
    public void A_file_that_is_held_is_waited_for()
    {
        new SettingsStore(File1).Update(settings => settings.DownloadFolder = "saved");
        var held = File.Open(File1, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
        var pauses = 0;
        var file = new AtomicJsonFile<AppSettings>(File1, _ =>
        {
            if (++pauses == 100) held.Dispose();
        });
        Assert.True(file.TryLoad(TimeSpan.FromSeconds(30), out var settings, out var isIntact));
        Assert.Equal(("saved", true, 100), (settings!.DownloadFolder, isIntact, pauses));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void A_file_that_stays_held_is_not_replaced(bool onlyBackup)
    {
        var store = new SettingsStore(File1);
        store.Update(settings => settings.DownloadFolder = "first");
        store.Update(settings => settings.DownloadFolder = "second");
        if (onlyBackup) File.Delete(File1);
        var names = Directory.GetFiles(_folder.Combine("data"));
        using (File.Open(onlyBackup ? File1 + ".bak" : File1, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        {
            Assert.False(new AtomicJsonFile<AppSettings>(File1).TryLoad(TimeSpan.Zero, out var settings, out _));
            Assert.Null(settings);
        }

        Assert.Equal(names, Directory.GetFiles(_folder.Combine("data")));
        Assert.Equal(onlyBackup ? "first" : "second", new SettingsStore(File1).DownloadFolder);
    }

    [Fact]
    public async Task Changes_made_before_the_settings_could_be_read_are_added_to_them()
    {
        new SettingsStore(File1).Update(settings => settings.DownloadFolder = "saved");
        SettingsStore store;
        using (File.Open(File1, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        {
            store = new SettingsStore(File1);
            Assert.False(store.IsLoaded);
            Assert.False(store.Update(settings => settings.VideoContainer = VideoContainer.Mkv));
            Assert.Equal(VideoContainer.Mkv, store.Current.VideoContainer);
            Assert.False(await store.LoadAsync(TimeSpan.Zero));
        }

        Assert.False(store.Update(settings => settings.Language = AppLanguage.English));
        Assert.Equal("saved", new SettingsStore(File1).DownloadFolder);
        Assert.True(await store.LoadAsync(TimeSpan.Zero));
        foreach (var current in new[] { store.Current, new SettingsStore(File1).Current })
        {
            Assert.Equal(("saved", VideoContainer.Mkv, AppLanguage.English), (current.DownloadFolder, current.VideoContainer, current.Language));
        }
    }

    [Fact]
    public async Task Changes_are_written_soon()
    {
        using var store = new DownloadStore(File1, TimeSpan.FromMilliseconds(20));
        store.Load(() => new DownloadDocument { NextId = 42 });
        store.Schedule();
        await FakeTools.UntilAsync(() => File.Exists(File1));
        Assert.Contains("42", File.ReadAllText(File1), StringComparison.Ordinal);
    }

    [Fact]
    public void Error_log_has_one_line_per_error_and_stays_small()
    {
        var path = _folder.Combine("data", "error.log");
        var log = new ErrorLog(path, "0.1.0", () => "2026.01.02");
        log.Append(ErrorCode.Network, "failed: https://user:pw@example.com/v?token=secret\nmore", Platform.YouTube);
        var line = File.ReadAllLines(path).Single();
        Assert.DoesNotContain("secret", line, StringComparison.Ordinal);
        Assert.DoesNotContain("pw", line, StringComparison.Ordinal);
        foreach (var part in new[] { "Network", "YouTube", "0.1.0", "2026.01.02" }) Assert.Contains(part, line, StringComparison.Ordinal);

        for (var i = 0; i < 1000; i++) log.Append(ErrorCode.Unknown, new string('x', 3000));
        Assert.True(new FileInfo(path).Length + new FileInfo(path + ".old").Length < 1_100_000);
    }

    [Fact]
    public void Log_never_fails()
    {
        Directory.CreateDirectory(_folder.Combine("data", "error.log"));
        new ErrorLog(_folder.Combine("data", "error.log"), "1", () => null).Append(ErrorCode.Unknown, null);
    }

    [Fact]
    public void Folders()
    {
        Assert.True(DiskSpace.FreeBytes(_folder.Combine("not", "there")) > 0);
        Assert.Null(DiskSpace.FreeBytes(@"\\?\bad|path"));
        Assert.True(FolderAccess.IsWritable(_folder.Combine("mới")));
        Assert.Empty(Directory.GetFileSystemEntries(_folder.Combine("mới")));
        File.WriteAllText(_folder.Combine("file"), "");
        Assert.False(FolderAccess.IsWritable(_folder.Combine("file")));
        Assert.EndsWith(@"\FastDL", AppPaths.DefaultDownloadFolder(), StringComparison.Ordinal);
    }

    [Fact]
    public async Task Working_directories_of_others_are_not_swept()
    {
        var mine = WorkDirectory.NewName(@"C:\data");
        var used = WorkDirectory.NewName(@"c:\DATA");
        var other = WorkDirectory.NewName(@"C:\other");
        foreach (var name in new[] { mine, used, other }) WorkDirectory.Create(WorkDirectory.PathFor(_folder.Path, name));
        Assert.True((File.GetAttributes(_folder.Combine(".fastdl")) & FileAttributes.Hidden) != 0);
        await WorkDirectory.SweepAsync(_folder.Path, @"C:\data", name => name == used);
        Assert.Equal(new[] { used, other }.OrderBy(name => name), new DirectoryInfo(_folder.Combine(".fastdl")).GetDirectories().Select(d => d.Name).OrderBy(name => name));
        await WorkDirectory.SweepAsync(_folder.Path, @"C:\data", _ => false);
        await WorkDirectory.SweepAsync(_folder.Path, @"C:\other", _ => false);
        Assert.Empty(_folder.Names());
    }

    [Fact]
    public void A_parent_deleted_in_between_is_made_again()
    {
        var directory = WorkDirectory.PathFor(_folder.Path, WorkDirectory.NewName("data"));
        var calls = 0;
        WorkDirectory.Create(directory, path =>
        {
            if (++calls < 3) throw new DirectoryNotFoundException();
            Directory.CreateDirectory(path);
        });
        Assert.True(Directory.Exists(directory));
        Assert.True((File.GetAttributes(_folder.Combine(".fastdl")) & FileAttributes.Hidden) != 0);
    }

    [Theory]
    [InlineData("")]
    [InlineData("..")]
    [InlineData(@"..\..\other")]
    [InlineData(@"C:\Windows")]
    [InlineData("a|b")]
    [InlineData("0123ABCD-0123456789ab")]
    [InlineData("0123abcd-0123456789ab\n")]
    public void Only_own_names_become_working_directories(string name)
    {
        Assert.False(WorkDirectory.IsName(name));
        Assert.Throws<ArgumentException>(() => WorkDirectory.PathFor(_folder.Path, name));
        Assert.True(WorkDirectory.IsName(WorkDirectory.NewName("data")));
    }

    [Fact]
    public void A_folder_must_leave_room_for_partial_files()
    {
        // Drive, 150 characters and a last part that makes the length exact.
        string Folder(int length) => (_folder.Path + @"\" + new string('a', 60) + @"\").PadRight(length, 'b');
        Assert.True(FolderAccess.IsWritable(Folder(195)));
        Assert.False(FolderAccess.IsWritable(Folder(196)));
    }

    [Fact]
    public void The_closest_existing_folder()
    {
        Assert.Equal(_folder.Path, FolderAccess.NearestExisting(_folder.Combine("a", "b")));
        Assert.Null(FolderAccess.NearestExisting(""));
    }

    [Fact]
    public void The_log_of_a_crash_keeps_the_message()
    {
        var path = _folder.Combine("data", "error.log");
        new ErrorLog(path, "1", () => null).AppendCrash(new InvalidOperationException("reason " + new string('x', 5000)));
        Assert.Contains("crash: System.InvalidOperationException: reason", File.ReadAllText(path), StringComparison.Ordinal);
    }

    [Fact]
    public async Task Deleting_a_file_that_is_open_or_gone()
    {
        var path = _folder.Combine("a.mp4");
        File.WriteAllText(path, "x");
        using (File.Open(path, FileMode.Open, FileAccess.Read, FileShare.Read)) Assert.Equal(DeleteResult.InUse, await RecycleBin.DeleteAsync(path));
        Assert.True(File.Exists(path));
        Assert.Equal(DeleteResult.Deleted, await RecycleBin.DeleteAsync(_folder.Combine("gone.mp4")));
    }
}

public sealed class FileSaverTests : IDisposable
{
    private readonly TestFolder _folder = new();
    private readonly FileSaver _saver = new();

    private string Target => _folder.Combine("Tải về");

    public void Dispose() => _folder.Dispose();

    private string Save(DownloadItem item, string content = "x", string finished = "media.part")
    {
        var source = _folder.Combine(finished);
        File.WriteAllText(source, content);
        item.DownloadFolder = Target;
        var path = _saver.Save(item, source);
        Assert.False(File.Exists(source));
        Assert.Equal(content, File.ReadAllText(path));
        return path.Substring(Target.Length + 1);
    }

    private static DownloadItem Archive(string name) => new() { ArchiveType = "RAR", Title = name, FileName = name };

    [Fact]
    public void Archives_keep_their_name_and_go_to_numbered_folders()
    {
        Assert.Equal("Bộ.part1.rar", Save(Archive("Bộ.part1.rar"), "a"));
        Assert.Equal("Bộ.part2.rar", Save(Archive("Bộ.part2.rar")));
        Assert.Equal(@"1\Bộ.part1.rar", Save(Archive("Bộ.part1.rar"), "b"));
        Assert.Equal(@"2\BỘ.PART1.rar", Save(Archive("BỘ.PART1.rar"), "c"));
        Assert.Equal(@"1\Bộ.part2.rar", Save(Archive("Bộ.part2.rar")));
        Assert.Equal("a", File.ReadAllText(Path.Combine(Target, "Bộ.part1.rar")));
    }

    [Fact]
    public void A_file_named_like_the_folder_is_passed()
    {
        Save(Archive("a.zip"));
        File.WriteAllText(Path.Combine(Target, "1"), "");
        Assert.Equal(@"2\a.zip", Save(Archive("a.zip")));
    }

    [Fact]
    public void Every_file_is_marked_as_downloaded()
    {
        Save(Archive("a.zip"));
        Save(new DownloadItem { Title = "Clip", FileName = "Clip.mp4" });
        Save(new DownloadItem { Title = "Phim", Choice = new FormatChoice.Video(720) }, finished: "media.mp4");
        foreach (var name in new[] { "a.zip", "Clip.mp4", "Phim [720p].mp4" })
        {
            Assert.Equal("[ZoneTransfer]\r\nZoneId=3\r\n", ReadZone(Path.Combine(Target, name)));
        }
    }

    [Fact]
    public void Original_media_keeps_the_exact_name()
    {
        var name = new string('n', 130) + "  tập 01.MKV";
        Assert.Equal(name, Save(new DownloadItem { Title = "other", FileName = name }));
        Assert.Equal(name.Replace(".MKV", " (1).MKV"), Save(new DownloadItem { Title = "other", FileName = name }));
        Assert.Equal("a_b.mp4", Save(new DownloadItem { Title = "other", FileName = "a?b" }));
    }

    [Fact]
    public void Other_media_is_named_after_title_and_quality()
    {
        DownloadItem Item() => new() { Title = "Phim: 1", Choice = new FormatChoice.Video(720) };
        var name = Save(Item(), finished: "media.mp4");
        Assert.EndsWith(" [720p].mp4", name, StringComparison.Ordinal);
        Assert.Equal(name.Replace(".mp4", " (1).mp4"), Save(Item(), finished: "media.mp4"));
        Assert.EndsWith(".m4a", Save(new DownloadItem { Title = "Nhạc", FileName = "Nhạc.mp4", Choice = new FormatChoice.Audio(AudioContainer.M4a) }, finished: "media.m4a"), StringComparison.Ordinal);
    }

    [Fact]
    public void Media_without_a_name_gets_the_extension_of_its_content()
    {
        Assert.Equal("Test0001.ogg", Save(new DownloadItem { Title = "Test0001" }, content: "OggS...."));
        Assert.Equal("clip.exe.flac", Save(new DownloadItem { Title = "other", FileName = "clip.exe" }, content: "fLaC...."));
        Assert.Equal("Test0002.mp4", Save(new DownloadItem { Title = "Test0002" }));
    }

    private static string? ReadZone(string path)
    {
        using var handle = CreateFile(path + ":Zone.Identifier", 0x80000000, 1, IntPtr.Zero, 3, 0, IntPtr.Zero);
        if (handle.IsInvalid) return null;
        using var reader = new StreamReader(new FileStream(handle, FileAccess.Read), Encoding.ASCII);
        return reader.ReadToEnd();
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, EntryPoint = "CreateFileW")]
    private static extern SafeFileHandle CreateFile(string name, uint access, uint share, IntPtr security, uint disposition, uint flags, IntPtr template);
}
