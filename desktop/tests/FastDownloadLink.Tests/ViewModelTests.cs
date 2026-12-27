using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using FastDownloadLink.App.Controls;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.ViewModels;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Tools;
using Xunit;

namespace FastDownloadLink.Tests;

public class HomeViewModelTests
{
    private const string Url = "https://www.youtube.com/watch?v=abcdefghijk";
    private const string PixeldrainUrl = "https://pixeldrain.com/u/Test0001";

    private static string[] Actions(ErrorResult error) => error.Actions.Select(action => action.Text).ToArray();

    [Fact]
    public void Enter_reads_the_link_and_then_downloads_it() => ViewModelFixture.Run(async f =>
    {
        Assert.False(f.Home.CanDownload);
        f.Home.Input = Url;
        Assert.Equal("YouTube", f.Home.PlatformName);
        f.Home.SubmitCommand.Execute();
        Assert.IsType<LoadingResult>(f.Home.Result);
        f.Home.SubmitCommand.Execute();
        Assert.Single(f.Analyzer.Calls);

        f.Analyzer.Calls[0].Result.SetResult(new LinkContent.Single(ViewModelFixture.Info()));
        var single = await f.ResultAsync<SingleResult>();
        Assert.Equal(("Title 1", "Người đăng · 1:15"), (single.Title, single.Meta));
        Assert.Contains(single.SelectedOption, single.VideoOptions);
        Assert.True(f.Home.CanDownload);

        f.Home.SubmitCommand.Execute();
        await f.UntilAsync(() => f.Q.Queue.Snapshot().Count == 1 && f.Main.Notice != null);
        Assert.Equal("", f.Home.Input);
        Assert.IsType<IdleResult>(f.Home.Result);
        Assert.Equal(("NoticeAdded", "NoticeView"), (f.Main.Notice!.Text, f.Main.Notice.ActionText));
        f.Main.Notice.ActionCommand!.Execute(null);
        Assert.Null(f.Main.Notice);
        Assert.Equal(AppPage.Downloads, f.Main.CurrentPage);
    });

    [Theory]
    [InlineData("abc", "ErrorInvalidUrl")]
    [InlineData("https://www.youtube.com/playlist?list=PL123", "ErrorPlaylist")]
    public void Input_errors_disappear_with_the_next_change(string text, string expected) => ViewModelFixture.Run(async f =>
    {
        f.Home.Input = text;
        Assert.Null(f.Home.InputError);
        f.Home.SubmitCommand.Execute();
        Assert.Equal(expected, f.Home.InputError);
        f.Home.Input += "x";
        Assert.Null(f.Home.InputError);
        Assert.Empty(f.Analyzer.Calls);
        await Task.CompletedTask;
    });

    [Fact]
    public void Paste_takes_the_first_link() => ViewModelFixture.Run(async f =>
    {
        f.Home.Input = "typed";
        f.Shell.Clipboard = "no link here";
        Assert.False(f.Home.TryPasteLink());
        f.Home.PasteCommand.Execute();
        Assert.Equal(("typed", "NoticeNoLink"), (f.Home.Input, f.Main.Notice?.Text));

        f.Shell.Clipboard = "look: " + Url + " wow";
        Assert.True(f.Home.TryPasteLink());
        Assert.Equal(Url, f.Home.Input);
        Assert.IsType<LoadingResult>(f.Home.Result);
        f.Home.PasteCommand.Execute(); // Starts again, and the first attempt does not matter any more.
        Assert.Equal(2, f.Analyzer.Calls.Count);
        Assert.True(f.Analyzer.Calls[0].Token.IsCancellationRequested);
        f.Analyzer.Calls[1].Result.SetResult(new LinkContent.Single(ViewModelFixture.Info()));
        await f.ResultAsync<SingleResult>();
    });

    [Fact]
    public void Another_link_or_escape_ends_the_analysis() => ViewModelFixture.Run(async f =>
    {
        f.Home.Input = Url;
        f.Home.SubmitCommand.Execute();
        f.Home.CancelAnalysisCommand.Execute();
        Assert.IsType<IdleResult>(f.Home.Result);
        Assert.Equal(Url, f.Home.Input);
        f.Home.SubmitCommand.Execute();
        f.Home.Input = Url + "&utm_source=x"; // Still the same content.
        Assert.IsType<LoadingResult>(f.Home.Result);
        f.Home.ClearCommand.Execute();
        Assert.IsType<IdleResult>(f.Home.Result);
        await Task.Delay(50);
        Assert.IsType<IdleResult>(f.Home.Result);
        Assert.All(f.Analyzer.Calls, call => Assert.True(call.Token.IsCancellationRequested));
    });

    [Theory]
    [InlineData(ErrorCode.Network, Url, "ActionRetry")]
    [InlineData(ErrorCode.ExtractorError, Url, "ActionUpdate,ActionRetry")]
    [InlineData(ErrorCode.Unknown, Url, "ActionRetry,ActionUpdate")]
    [InlineData(ErrorCode.Unknown, PixeldrainUrl, "ActionRetry")]
    [InlineData(ErrorCode.LoginRequired, Url, "")]
    public void Errors_offer_what_can_help(ErrorCode code, string url, string expected) => ViewModelFixture.Run(async f =>
    {
        var error = await f.FailAsync(url, code);
        Assert.Equal(expected, string.Join(",", Actions(error)));
        f.Home.SubmitCommand.Execute();
        Assert.Equal(expected.Length == 0 ? 1 : 2, f.Analyzer.Calls.Count);
    });

    [Fact]
    public void Unsupported_pages_have_no_action() => ViewModelFixture.Run(async f =>
    {
        f.Home.Input = "https://pixeldrain.com/d/Test0001";
        f.Home.SubmitCommand.Execute();
        Assert.Equal("ErrorUnsupportedUrl", ((ErrorResult)f.Home.Result).Message);
        Assert.Empty(((ErrorResult)f.Home.Result).Actions);
        Assert.Empty(f.Analyzer.Calls);
        await Task.CompletedTask;
    });

    [Fact]
    public void Update_leaves_only_retry() => ViewModelFixture.Run(async f =>
    {
        var error = await f.FailAsync(Url, ErrorCode.ExtractorError);
        error.Actions[0].Command.Execute(null);
        Assert.True(f.Home.EngineUpdating);
        Assert.False(f.Settings.CanUpdateEngine);
        Assert.Equal("EngineChecking", f.Settings.EngineText);
        f.OnNewVersion!();
        await f.UntilAsync(() => f.Settings.EngineText == "StatusUpdating");
        f.EngineVersion = "2026.02.01";
        f.Update!.SetResult(YtDlpUpdateResult.Updated);
        await f.UntilAsync(() => !f.Home.EngineUpdating);
        Assert.Equal(new[] { "ActionRetry" }, Actions(error));
        Assert.Equal(("NoticeEngineUpdated", "2026.02.01"), (f.Main.Notice!.Text, f.Settings.EngineText));

        error.Actions[0].Command.Execute(null);
        f.Analyzer.Calls.Last().Result.SetException(new AppException(ErrorCode.ExtractorError, "again"));
        Assert.Equal(new[] { "ActionUpdate", "ActionRetry" }, Actions(await f.ResultAsync<ErrorResult>()));
    });

    [Theory]
    [InlineData(null, "NoticeEngineFailed")]
    [InlineData(YtDlpUpdateResult.Skipped, "NoticeEngineBusy")]
    [InlineData(YtDlpUpdateResult.UpToDate, "NoticeEngineLatest")]
    public void Result_of_an_update_is_told(YtDlpUpdateResult? result, string expected) => ViewModelFixture.Run(async f =>
    {
        f.Settings.UpdateEngineCommand.Execute();
        if (result == null) f.Update!.SetException(new AppException(ErrorCode.Network, "x"));
        else f.Update!.SetResult(result.Value);
        await f.UntilAsync(() => f.Main.Notice != null);
        Assert.Equal(expected, f.Main.Notice!.Text);
        Assert.Equal(result == null ? 1 : 0, f.Logged.Count);
        Assert.True(f.Settings.CanUpdateEngine);
    });

    [Fact]
    public void A_link_continues_once_the_programs_are_there() => ViewModelFixture.Run(async f =>
    {
        f.Tools.Set(ToolSetupState.Installing, 12);
        await f.UntilAsync(() => f.Main.ToolStatusText == "ToolsDownloading");
        Assert.Null(f.Main.ToolRetryCommand);
        f.Home.Input = Url;
        f.Home.SubmitCommand.Execute();
        f.Tools.Set(ToolSetupState.Failed);
        f.Analyzer.Calls[0].Result.SetException(ToolsUnavailableException.Create());
        await f.ResultAsync<IdleResult>();
        await f.UntilAsync(() => f.Main.ToolRetryCommand != null);
        Assert.Equal("ToolsFailed", f.Main.ToolStatusText);
        f.Main.ToolRetryCommand!.Execute(null);
        Assert.Equal(1, f.Tools.Retries);
        f.Main.CurrentPage = AppPage.Settings;
        Assert.Null(f.Main.ToolStatusText);
        f.Tools.Set(ToolSetupState.Ready);
        await f.UntilAsync(() => f.Analyzer.Calls.Count == 2);
        Assert.IsType<LoadingResult>(f.Home.Result);
        Assert.Null(f.Main.ToolStatusText);
    });

    [Theory]
    [InlineData(Url)]
    [InlineData(PixeldrainUrl)]
    public void A_link_pasted_during_an_update_is_read_at_once(string url) => ViewModelFixture.Run(async f =>
    {
        await f.FailAsync(Url + "1", ErrorCode.ExtractorError);
        f.Home.UpdateEngineCommand.Execute();
        f.Home.SubmitCommand.Execute(); // The failed link waits for the update.
        Assert.Single(f.Analyzer.Calls);
        f.Shell.Clipboard = url;
        Assert.True(f.Home.TryPasteLink());
        Assert.IsType<LoadingResult>(f.Home.Result);
        Assert.Equal(2, f.Analyzer.Calls.Count);
        f.Analyzer.Calls[1].Result.SetResult(new LinkContent.Single(ViewModelFixture.Info()));
        await f.ResultAsync<SingleResult>();
        Assert.True(f.Home.EngineUpdating);
    });

    [Fact]
    public void An_update_that_fails_in_an_unexpected_way_ends() => ViewModelFixture.Run(async f =>
    {
        f.Settings.UpdateEngineCommand.Execute();
        f.Update!.SetException(new IOException("x"));
        await f.UntilAsync(() => f.Main.Notice != null);
        Assert.Equal(("NoticeEngineFailed", true), (f.Main.Notice!.Text, f.Settings.CanUpdateEngine));
        Assert.Single(f.Logged);
    });

    [Fact]
    public void Full_disk_is_shown_until_another_choice() => ViewModelFixture.Run(async f =>
    {
        f.Q.FreeBytes = 1;
        var single = (SingleResult)await f.OpenAsync(Url);
        f.Home.DownloadCommand.Execute();
        await f.UntilAsync(() => f.Home.NoSpace);
        Assert.Same(single, f.Home.Result);
        Assert.Empty(f.Q.Queue.Snapshot());
        await f.UntilAsync(() => f.Home.CanDownload);
        single.SelectedOption = single.AudioOptions[0];
        Assert.False(f.Home.NoSpace);
    });

    [Theory]
    [InlineData(AlreadyDownloadedChoice.None, 1, false)]
    [InlineData(AlreadyDownloadedChoice.Open, 1, true)]
    [InlineData(AlreadyDownloadedChoice.DownloadAgain, 2, false)]
    public void Downloaded_before(AlreadyDownloadedChoice choice, int items, bool opened) => ViewModelFixture.Run(async f =>
    {
        await f.OpenAsync(Url);
        f.Home.DownloadCommand.Execute();
        (await f.Q.Downloader.StartAsync(1)).Finish();
        await f.UntilAsync(() => f.Downloads.Done!.Count == 1 && f.Home.Input.Length == 0);
        await f.OpenAsync(Url);
        bool? archive = null;
        f.Dialogs.OnDownloaded = isArchive =>
        {
            archive = isArchive;
            return choice;
        };
        f.Home.DownloadCommand.Execute();
        await f.UntilAsync(() => archive != null && (f.Home.CanDownload || f.Home.Input.Length == 0));
        Assert.False(archive);
        Assert.Equal(items, f.Q.Queue.Snapshot().Count);
        Assert.Equal(opened, f.Shell.Opened.Count == 1);
    });

    [Fact]
    public void List_selection() => ViewModelFixture.Run(async f =>
    {
        var infos = new[]
        {
            ViewModelFixture.Info("a", platform: Platform.Pixeldrain, size: 1_000_000),
            ViewModelFixture.Info("b", archive: "ZIP", platform: Platform.Pixeldrain, size: 2_000_000),
            ViewModelFixture.Info("c", archive: "RAR", platform: Platform.Pixeldrain, available: false, size: 5),
        };
        var content = new LinkContent.FileList(new MediaList("L", "Danh sách", Platform.Pixeldrain, infos));
        var list = (ListResult)await f.OpenAsync("https://pixeldrain.com/l/List0001", content);
        Assert.Equal(("0/2", (bool?)false, false), (list.CountText, list.AllChecked, f.Home.CanDownload));
        Assert.Equal("FileCountOther · 3 MB", list.Meta);
        Assert.Equal("FileUnavailable", list.Items[2].StatusText);
        Assert.True(list.Items[1].IsArchive);

        list.Items[1].IsChecked = true;
        Assert.Equal(("1/2", (bool?)null, true), (list.CountText, list.AllChecked, f.Home.CanDownload));
        list.Items[2].IsChecked = true;
        Assert.False(list.Items[2].IsChecked);
        list.ToggleAllCommand.Execute(null);
        Assert.Equal(("2/2", (bool?)true), (list.CountText, list.AllChecked));
        list.ToggleAllCommand.Execute(null);
        Assert.Equal("0/2", list.CountText);
        list.ToggleAllCommand.Execute(null);
        f.Home.DownloadCommand.Execute();
        await f.UntilAsync(() => f.Q.Queue.Snapshot().Count == 2);
        Assert.Equal(new[] { "Title a", "Title b" }, f.Q.Queue.Snapshot().Select(item => item.Title));
        await f.UntilAsync(() => f.Home.Input.Length == 0);
        (await f.Q.Downloader.StartAsync("Title a")).Finish();
        await f.UntilAsync(() => f.Downloads.Done!.Count == 1);
        list = (ListResult)await f.OpenAsync("https://pixeldrain.com/l/List0001", content);
        Assert.Equal("FileDownloaded", list.Items[0].StatusText);
        Assert.True(list.Items[0].CanSelect);
    });
}

public class DownloadsViewModelTests
{
    private static DownloadRowViewModel Row(ViewModelFixture f, string title) =>
        f.Downloads.Active!.Concat(f.Downloads.Done!).Single(row => row.Title == title);

    [Fact]
    public void Rows_keep_their_instance_and_change_the_list_when_done() => ViewModelFixture.Run(async f =>
    {
        f.Q.Queue.Add(new[] { f.Q.Item("a"), f.Q.Item("b"), f.Q.Item("c") });
        await f.UntilAsync(() => f.Downloads.Active!.Count == 3 && Row(f, "b").State == DownloadRowState.Downloading);
        Assert.Equal(new[] { "a", "b", "c" }, f.Downloads.Active!.Select(row => row.Title));
        var row = Row(f, "a");
        Assert.Equal(("YouTube · 720p", (string?)null), (row.Details, row.StatusText));
        Assert.Equal(DownloadRowState.Waiting, Row(f, "c").State);

        var download = await f.Q.Downloader.StartAsync("a");
        download.Report(new DownloadProgress(0.629, 2_400_000, 18, 1, 2));
        await f.UntilAsync(() => row.StatusText != null);
        Assert.Equal(("62% · 2.4 MB/s · Eta", 62.9), (row.StatusText, Math.Round(row.Progress, 1)));
        Assert.Equal(0.31, Math.Round(f.Main.TaskbarProgress!.Value, 2));
        download.Process();
        await f.UntilAsync(() => row.State == DownloadRowState.Processing);
        Assert.Null(row.StatusText);
        Assert.Same(row, Row(f, "a"));

        var flashes = 0;
        f.Main.DownloadsEnded += (_, _) => flashes++;
        download.Finish(new string('x', 1500));
        await f.UntilAsync(() => f.Downloads.Done!.Count == 1);
        Assert.Equal(("YouTube · 720p · 1.5 kB", "DateToday"), (Row(f, "a").Details, Row(f, "a").DateGroup));
        foreach (var title in new[] { "b", "c" }) (await f.Q.Downloader.StartAsync(title)).Finish();
        await f.UntilAsync(() => f.Downloads.Active!.Count == 0 && flashes == 1);
        Assert.Null(f.Main.TaskbarProgress);
    });

    [Fact]
    public void Failures() => ViewModelFixture.Run(async f =>
    {
        var codes = new[] { ErrorCode.Network, ErrorCode.LoginRequired, ErrorCode.ExtractorError, ErrorCode.StoragePermissionDenied };
        for (var i = 0; i < codes.Length; i++)
        {
            f.Q.Add(codes[i].ToString());
            (await f.Q.Downloader.StartAsync(i + 1)).Fail(codes[i]);
        }

        await f.UntilAsync(() => f.Downloads.Active!.Count(row => row.StatusText?.StartsWith("Error", StringComparison.Ordinal) == true) == 4);
        Assert.Equal(
            new[] { DownloadRowState.Failed, DownloadRowState.FailedFinal, DownloadRowState.FailedNeedsUpdate, DownloadRowState.Failed },
            f.Downloads.Active!.Select(row => row.State));
        Assert.Equal("ErrorFolder", Row(f, "StoragePermissionDenied").StatusText);

        var broken = Row(f, "ExtractorError");
        f.Downloads.UpdateCommand.Execute(broken);
        Assert.Equal(DownloadRowState.FailedUpdating, broken.State);
        Assert.False(f.Downloads.UpdateCommand.CanExecute());
        f.Update!.SetResult(YtDlpUpdateResult.UpToDate);
        await f.UntilAsync(() => broken.State == DownloadRowState.Failed);
        await f.Q.IdleAsync();
        f.Downloads.RetryCommand.Execute(broken);
        (await f.Q.Downloader.StartAsync(5)).Fail(ErrorCode.ExtractorError);
        await f.UntilAsync(() => broken.State == DownloadRowState.FailedNeedsUpdate);
        f.Downloads.RemoveCommand.Execute(broken);
        await f.UntilAsync(() => f.Downloads.Active!.Count == 3);
    });

    [Fact]
    public void Commands_of_a_completed_row() => ViewModelFixture.Run(async f =>
    {
        f.Q.Add("a");
        (await f.Q.Downloader.StartAsync(1)).Finish();
        await f.UntilAsync(() => f.Downloads.Done!.Count == 1);
        var row = Row(f, "a");
        var path = row.Item.FilePath!;
        f.Downloads.OpenCommand.Execute(row);
        await f.UntilAsync(() => f.Shell.Opened.Count == 1);
        Assert.Equal(path, f.Shell.Opened[0]);
        f.Downloads.CopyLinkCommand.Execute(row);
        Assert.Equal(("https://example.com/source/a", "NoticeCopied"), (f.Shell.Clipboard, f.Main.Notice!.Text));

        f.Dialogs.Delete = DeleteChoice.WithFile;
        f.Q.InUse = true;
        f.Downloads.DeleteCommand.Execute(row);
        await f.UntilAsync(() => f.Main.Notice!.Text == "NoticeFileInUse");
        File.Delete(path);
        f.Downloads.OpenCommand.Execute(row);
        await f.UntilAsync(() => row.State == DownloadRowState.FileMissing);
        Assert.Single(f.Shell.Opened);
        f.Downloads.DownloadAgainCommand.Execute(row);
        await f.UntilAsync(() => f.Downloads.Done!.Count == 0 && f.Downloads.Active!.Count == 1);
        f.Downloads.CancelCommand.Execute(f.Downloads.Active![0]);
        await f.UntilAsync(() => f.Downloads.Active![0].State == DownloadRowState.Cancelled);
    });

    [Fact]
    public void A_list_that_cannot_be_read_is_reported() => ViewModelFixture.Run(async f =>
    {
        using var held = File.Open(f.Q.ListPath, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        await f.Q.Queue.LoadAsync();
        f.Downloads.OnLoaded();
        Assert.Equal("NoticeFileInUse", f.Main.Notice!.Text);
    });

    [Fact]
    public void Files_that_are_refused_or_replaced() => ViewModelFixture.Run(async f =>
    {
        f.Q.Add("a");
        (await f.Q.Downloader.StartAsync(1)).Finish();
        await f.UntilAsync(() => f.Downloads.Done!.Count == 1);
        await f.Q.IdleAsync();
        var row = Row(f, "a");
        var path = row.Item.FilePath!;
        f.Shell.OpenResult = OpenFileResult.Refused;
        f.Downloads.OpenCommand.Execute(row);
        await f.UntilAsync(() => f.Main.Notice?.Text == "ErrorUnsupportedFile");
        f.Downloads.ShowInFolderCommand.Execute(row);
        Assert.Equal("folder " + f.Q.Target + "|" + path, f.Shell.Opened.Last());

        // Another item takes the name: only the folder of the first one is known then.
        File.Delete(path);
        f.Q.Add("a");
        (await f.Q.Downloader.StartAsync(2)).Finish();
        await f.UntilAsync(() => row.State == DownloadRowState.FileMissing);
        f.Downloads.ShowInFolderCommand.Execute(row);
        Assert.Equal("folder " + f.Q.Target + "|", f.Shell.Opened.Last());
    });

    [Fact]
    public void Days_and_order_after_a_restart() => ViewModelFixture.Run(async f =>
    {
        f.Q.Now = new DateTimeOffset(new DateTime(2026, 3, 10, 12, 0, 0));
        f.Now = new DateTime(2026, 3, 10, 23, 0, 0);
        for (var i = 1; i <= 3; i++)
        {
            f.Q.Add("n" + i);
            (await f.Q.Downloader.StartAsync(i)).Finish();
            await f.UntilAsync(() => f.Downloads.Done!.Count == i);
            f.Q.Now += TimeSpan.FromDays(1);
        }

        f.Now = new DateTime(2026, 3, 13, 0, 1, 0);
        f.Main.CurrentPage = AppPage.Downloads;
        Assert.Equal(new[] { "n3", "n2", "n1" }, f.Downloads.Done!.Select(row => row.Title));
        Assert.Equal(new[] { "DateYesterday", "Mar 11", "Mar 10" }, f.Downloads.Done!.Select(row => row.DateGroup));
        f.Downloads.OnLoaded();
        Assert.Equal(new[] { "n3", "n2", "n1" }, f.Downloads.Done!.Select(row => row.Title));
    });
}

public class MainAndSettingsViewModelTests
{
    [Fact]
    public void Closing_without_downloads_asks_nothing() => ViewModelFixture.Run(async f => Assert.True(await f.Main.TryCloseAsync()));

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void Closing_during_downloads(bool stop) => ViewModelFixture.Run(async f =>
    {
        var id = f.Q.Add("a");
        await f.Q.Downloader.StartAsync(1);
        f.Dialogs.OnClose = request =>
        {
            Assert.Equal(1, request.RunningCount);
            return stop;
        };
        Assert.Equal(stop, await f.Main.TryCloseAsync());
        Assert.Equal(stop ? DownloadStatus.Interrupted : DownloadStatus.Downloading, f.Q.Status(id));
    });

    [Fact]
    public void The_question_follows_the_downloads() => ViewModelFixture.Run(async f =>
    {
        f.Q.Add("a");
        f.Q.Add("b");
        await f.Q.Downloader.StartAsync(2);
        var finished = false;
        var one = false;
        f.Dialogs.OnClose = request =>
        {
            // A real dialog runs the work of the UI thread while it is open; this one is told directly.
            request.Finished += (_, _) => finished = true;
            var ui = (UiThread)System.Threading.SynchronizationContext.Current!;
            f.Q.Downloader.All[0].Finish();
            ui.RunUntil(() => one |= request.RunningCount == 1);
            f.Q.Downloader.All[1].Finish();
            ui.RunUntil(() => finished);
            return false;
        };
        Assert.True(await f.Main.TryCloseAsync());
        Assert.True(one);
    });

    [Fact]
    public void Pages() => ViewModelFixture.Run(async f =>
    {
        f.Main.CurrentPage = AppPage.Downloads;
        f.Downloads.SelectedTab = DownloadsTab.Done;
        f.Main.CurrentPage = AppPage.Downloads;
        Assert.Equal(DownloadsTab.Done, f.Downloads.SelectedTab);
        f.Main.CurrentPage = AppPage.Settings;
        f.Main.CurrentPage = AppPage.Downloads;
        Assert.Equal(DownloadsTab.Active, f.Downloads.SelectedTab);

        f.Settings.OpenLicensesCommand.Execute();
        f.Settings.OpenLicenseCommand.Execute(f.Settings.Licenses[1]);
        Assert.Equal((SettingsSubPage.LicenseText, "yt-dlp"), (f.Settings.SubPage!.Value, f.Settings.SelectedLicense!.Name));
        f.Settings.BackCommand.Execute();
        Assert.Equal(SettingsSubPage.Licenses, f.Settings.SubPage);
        f.Main.CurrentPage = AppPage.Settings;
        Assert.Null(f.Settings.SubPage);
        await Task.CompletedTask;
    });

    [Fact]
    public void Settings() => ViewModelFixture.Run(async f =>
    {
        f.Settings.Language = AppLanguage.Vietnamese;
        f.Settings.VideoFormat = VideoContainer.Mkv;
        Assert.Equal(new[] { AppLanguage.Vietnamese }, f.Languages);
        f.Dialogs.Folder = f.Q.Folder.Combine("mới");
        f.Settings.ChooseFolderCommand.Execute();
        await f.UntilAsync(() => f.Settings.DownloadFolder == f.Dialogs.Folder);
        File.WriteAllText(f.Q.Folder.Combine("file"), "");
        f.Dialogs.Folder = f.Q.Folder.Combine("file");
        f.Settings.ChooseFolderCommand.Execute();
        await f.UntilAsync(() => f.Main.Notice?.Text == "NoticeFolderDenied");
        Assert.EndsWith("mới", f.Settings.DownloadFolder, StringComparison.Ordinal);
        Assert.Equal(VideoContainer.Mkv, f.Q.Settings.Current.VideoContainer);
        f.EngineVersion = null;
        Assert.Equal(("EngineMissing", false), (f.Settings.EngineText, f.Settings.CanUpdateEngine));
    });

    [Fact]
    public void Folder_dialog_and_missing_browser() => ViewModelFixture.Run(async f =>
    {
        f.Q.Settings.Update(settings => settings.DownloadFolder = f.Q.Folder.Combine("gone", "deeper"));
        f.Dialogs.Folder = null;
        f.Settings.ChooseFolderCommand.Execute();
        await f.UntilAsync(() => f.Dialogs.StartFolder != null);
        Assert.Equal(f.Q.Folder.Path, f.Dialogs.StartFolder);
        f.Settings.OpenSourceCommand.Execute();
        Assert.Null(f.Main.Notice);
        f.Shell.HasBrowser = false;
        f.Settings.OpenSourceCommand.Execute();
        Assert.Equal("ErrorUnknown", f.Main.Notice!.Text);
    });

    [Fact]
    public void Closing_is_announced_before_the_downloads_are_stopped() => ViewModelFixture.Run(async f =>
    {
        var id = f.Q.Add("a");
        await f.Q.Downloader.StartAsync(1);
        var announced = new System.Collections.Generic.List<DownloadStatus>();
        f.Main.Closing += () => announced.Add(f.Q.Status(id));
        f.Dialogs.OnClose = _ => false;
        await f.Main.TryCloseAsync();
        Assert.Empty(announced);
        f.Dialogs.OnClose = _ => true;
        await f.Main.TryCloseAsync();
        Assert.Equal(new[] { DownloadStatus.Downloading }, announced);
    });

    [Fact]
    public void Every_license_has_its_text()
    {
        Assert.Equal("FastDownloadLink", LicenseEntry.All[0].Name);
        Assert.All(LicenseEntry.All, license => Assert.True(license.Text.Length > 500, license.Name));
        Assert.Equal(
            new[] { "GPL-3.0-or-later", "Unlicense, GPL-3.0-or-later", "GPL-3.0-or-later", "MIT", "LGPL-2.1-or-later", "MIT" },
            LicenseEntry.All.Select(license => license.LicenseName));
        Assert.Contains("GNU GENERAL PUBLIC LICENSE", LicenseEntry.All.Single(license => license.Name == "FFmpeg").Text, StringComparison.Ordinal);
        Assert.Contains("GNU LESSER GENERAL PUBLIC LICENSE", LicenseEntry.All.Single(license => license.Name == "7-Zip").Text, StringComparison.Ordinal);
    }
}
