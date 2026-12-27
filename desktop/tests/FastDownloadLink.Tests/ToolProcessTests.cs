using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using Xunit;

namespace FastDownloadLink.Tests;

public class ToolProcessTests
{
    private static Task<ToolResult> Run(TestFolder folder, params string[] args) => ToolProcess.RunAsync(FakeTools.Exe, args, folder.Path);

    [Theory]
    [InlineData("", "\"\"")]
    [InlineData("plain", "plain")]
    [InlineData(@"C:\a\b\", @"C:\a\b\")]
    [InlineData("two words", "\"two words\"")]
    [InlineData(@"C:\two words\", "\"C:\\two words\\\\\"")]
    [InlineData("a\"b", "\"a\\\"b\"")]
    [InlineData("a\\\"b", "\"a\\\\\\\"b\"")]
    [InlineData("%PATH%&calc|^", "%PATH%&calc|^")]
    public void Quoting(string argument, string expected) => Assert.Equal(expected, CommandLine.Quote(argument));

    [Fact]
    public void An_argument_with_nul_is_refused() => Assert.Throws<ArgumentException>(() => CommandLine.Quote("a\0b"));

    [Fact]
    public async Task Arguments_arrive_unchanged()
    {
        using var folder = new TestFolder();
        var args = new List<string>
        {
            "", " ", "plain", "two words", "tab\there", "line\nbreak", "\"", "\"\"", "a\"b c", "\\", "\\\\", "end\\", "end space\\", "end space\\\\",
            "\\\"", "a\\\\\"b", "a\\\\b c", "Tải phim ngắn (bản đẹp)", "日本語 \U0001F3B5", "-o", "--", "-x --exec calc", "%PATH%", "!x!", "a&b|c>d<e^f",
            "$(x)`y`;z", "https://example.com/watch?v=1&t=2%20s#a", "'single'", "\u00A0", "*.exe",
        };
        var random = new Random(1);
        const string alphabet = "\\\\\\\"\" ab\tệ";
        for (var i = 0; i < 300; i++)
        {
            args.Add(new string(Enumerable.Range(0, random.Next(9)).Select(_ => alphabet[random.Next(alphabet.Length)]).ToArray()));
        }

        var result = await Run(folder, new[] { "args" }.Concat(args).ToArray());
        var received = result.Output.Split(new[] { "\r\n" }, StringSplitOptions.None).Select(line => Encoding.UTF8.GetString(Convert.FromBase64String(line)));
        Assert.Equal(args.Append(""), received); // One more for the line break at the end.
    }

    [Fact]
    public async Task Output_exit_code_and_working_directory()
    {
        using var folder = new TestFolder();
        var result = await Run(folder, "echo", "Tiếng Việt \U0001F3B5", "7");
        Assert.Equal(7, result.ExitCode);
        Assert.Equal("Tiếng Việt \U0001F3B5\r\n" + folder.Path + "\r\n", result.Output);
        Assert.Equal("Tiếng Việt \U0001F3B5", result.ErrorOutput);
    }

    [Fact]
    public async Task Input_is_closed()
    {
        using var folder = new TestFolder();
        Assert.Equal("-1", (await Run(folder, "stdin")).Output.Trim());
    }

    [Fact]
    public async Task Full_pipes_do_not_block_and_only_the_last_lines_are_kept()
    {
        using var folder = new TestFolder();
        var lines = 0;
        var result = await ToolProcess.RunAsync(FakeTools.Exe, new[] { "flood", "5000" }, folder.Path, _ => lines++);
        Assert.Equal(5000, lines);
        foreach (var (text, prefix) in new[] { (result.Output, "out "), (result.ErrorOutput, "err ") })
        {
            var kept = text.Split('\n');
            Assert.Equal(ToolProcess.TailLines, kept.Length);
            Assert.StartsWith(prefix + "4800.", kept[0], StringComparison.Ordinal);
        }
    }

    [Fact]
    public async Task Too_much_output_ends_the_program()
    {
        using var folder = new TestFolder();
        var error = await Assert.ThrowsAsync<AppException>(
            () => ToolProcess.RunAsync(FakeTools.Exe, new[] { "flood", "100000000" }, folder.Path, maxOutputChars: 100_000));
        Assert.Equal(ErrorCode.Unknown, error.Code);
    }

    [Fact]
    public async Task A_failing_line_handler_ends_the_program()
    {
        using var folder = new TestFolder();
        await Assert.ThrowsAsync<FormatException>(
            () => ToolProcess.RunAsync(FakeTools.Exe, new[] { "tree", folder.Path, "1" }, folder.Path, _ => throw new FormatException()));
        AssertEnded(folder, 0);
    }

    [Fact]
    public async Task Missing_program_is_an_error()
    {
        using var folder = new TestFolder();
        var error = await Assert.ThrowsAsync<AppException>(() => ToolProcess.RunAsync(folder.Combine("none.exe"), new string[0], folder.Path));
        Assert.Contains("none.exe", error.Detail!, StringComparison.Ordinal);
        Assert.DoesNotContain("Thư mục", error.Detail!, StringComparison.Ordinal);
    }

    [Fact]
    public async Task Cancelling_ends_the_whole_tree_and_releases_its_files()
    {
        using var folder = new TestFolder();
        var work = Directory.CreateDirectory(folder.Combine("work")).FullName;
        using var cancel = new CancellationTokenSource();
        var run = ToolProcess.RunAsync(FakeTools.Exe, new[] { "tree", work, "2" }, work, cancellationToken: cancel.Token);
        await FakeTools.UntilAsync(() => File.Exists(Path.Combine(work, "2.pid")));
        var processes = ProcessIds(work);
        Assert.Equal(3, processes.Count);
        Assert.All(processes, id => Assert.True(FakeTools.IsRunning(id)));

        var elapsed = Stopwatch.StartNew();
        cancel.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => run);
        Assert.All(processes, id => Assert.False(FakeTools.IsRunning(id)));
        Assert.True(await WorkDirectory.DeleteAsync(work));
        Assert.True(elapsed.Elapsed < TimeSpan.FromSeconds(3), elapsed.Elapsed.ToString());
    }

    [Fact]
    public async Task Cancelled_before_the_start()
    {
        using var folder = new TestFolder();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(
            () => ToolProcess.RunAsync(FakeTools.Exe, new[] { "tree", folder.Path, "0" }, folder.Path, cancellationToken: new CancellationToken(true)));
        Assert.Empty(folder.Names());
    }

    [Fact]
    public async Task A_child_left_behind_is_ended()
    {
        using var folder = new TestFolder();
        var result = await Run(folder, "orphan", folder.Path);
        Assert.Equal(0, result.ExitCode);
        Assert.Contains("done", result.Output, StringComparison.Ordinal);
        AssertEnded(folder, 0);
    }

    private static List<int> ProcessIds(string directory) =>
        Directory.GetFiles(directory, "*.pid").Select(path => int.Parse(File.ReadAllText(path), CultureInfo.InvariantCulture)).ToList();

    private static void AssertEnded(TestFolder folder, int atLeast)
    {
        var ids = ProcessIds(folder.Path);
        Assert.True(ids.Count > atLeast);
        Assert.All(ids, id => Assert.False(FakeTools.IsRunning(id)));
    }
}
