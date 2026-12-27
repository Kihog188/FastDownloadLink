using System;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Text.RegularExpressions;
using System.Threading;
using FastDownloadLink.App;
using FastDownloadLink.App.Text;
using FastDownloadLink.Core.Model;
using Xunit;

namespace FastDownloadLink.Tests;

public class AppTextTests
{
    private static readonly CultureInfo English = CultureInfo.GetCultureInfo("en-US");
    private static readonly CultureInfo Vietnamese = CultureInfo.GetCultureInfo("vi-VN");

    [Theory]
    [InlineData(0, "0 B", "0 B")]
    [InlineData(999, "999 B", "999 B")]
    [InlineData(1500, "1.5 kB", "1,5 kB")]
    [InlineData(78_400_000, "78.4 MB", "78,4 MB")]
    [InlineData(163_000_000, "163 MB", "163 MB")]
    [InlineData(999_600, "1 MB", "1 MB")]
    [InlineData(5_300_000_000, "5.3 GB", "5,3 GB")]
    public void Sizes(long bytes, string english, string vietnamese)
    {
        Assert.Equal(english, Formatters.Bytes(bytes, English));
        Assert.Equal(vietnamese, Formatters.Bytes(bytes, Vietnamese));
    }

    [Theory]
    [InlineData(0, "0:00")]
    [InlineData(75, "1:15")]
    [InlineData(3599, "59:59")]
    [InlineData(3661, "1:01:01")]
    public void Durations(long seconds, string expected) => Assert.Equal(expected, Formatters.Duration(seconds));

    [Fact]
    public void Percentages_and_dates()
    {
        Assert.Equal(new[] { 0, 29, 99, 100 }, new[] { -1, 0.29, 0.9999, 1 }.Select(Formatters.Percent));
        var today = new DateTime(2026, 12, 25);
        Assert.Equal(("20 thg 12", "Dec 20"), (Formatters.Date(new DateTime(2026, 12, 20), today, Vietnamese), Formatters.Date(new DateTime(2026, 12, 20), today, English)));
        Assert.Equal(("5 thg 1, 2025", "Jan 5, 2025"), (Formatters.Date(new DateTime(2025, 1, 5), today, Vietnamese), Formatters.Date(new DateTime(2025, 1, 5), today, English)));
    }

    [Fact]
    public void Every_text_used_in_code_exists()
    {
        var folder = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app");
        var keys = Regex.Matches(File.ReadAllText(Path.Combine(folder, "Strings.vi.xaml")), "x:Key=\"([^\"]+)\"").Cast<Match>().Select(match => match.Groups[1].Value).ToList();
        foreach (ErrorCode code in Enum.GetValues(typeof(ErrorCode))) Assert.Contains(ModelText.ErrorKey(code), keys);
        var used = Directory.GetFiles(Path.Combine(folder, "code"), "*.cs")
            .SelectMany(file => Regex.Matches(File.ReadAllText(file), "(?:Text|Show)\\((?:[^\"()]*\\? )?\"([A-Za-z]+)\"(?: : \"([A-Za-z]+)\")?").Cast<Match>())
            .SelectMany(match => new[] { match.Groups[1].Value, match.Groups[2].Value })
            .Where(key => key.Length > 0)
            .Distinct()
            .ToList();
        Assert.True(used.Count > 30, used.Count.ToString(CultureInfo.InvariantCulture));
        Assert.Equal(Array.Empty<string>(), used.Except(keys));
    }

    [Fact]
    public void The_app_can_end_right_after_it_was_activated()
    {
        for (var i = 0; i < 100; i++)
        {
            var name = "FastDownloadLink-test-" + Guid.NewGuid().ToString("N");
            var first = SingleInstance.TryStart(name)!;
            Assert.Null(SingleInstance.TryStart(name));
            if (i % 2 == 0) Thread.Yield();
            first.Dispose();
        }
    }

    [Fact]
    public void A_start_while_the_first_is_closing_takes_its_place()
    {
        var name = "FastDownloadLink-test-" + Guid.NewGuid().ToString("N");
        var first = SingleInstance.TryStart(name)!;
        using var asked = new ManualResetEventSlim();
        first.Activated += () =>
        {
            first.StopAnswering(); // Closes at the very moment it is asked.
            asked.Set();
        };
        SingleInstance? second = null;
        var start = new Thread(() => second = SingleInstance.TryStart(name));
        start.Start();
        Assert.True(asked.Wait(TimeSpan.FromSeconds(5)));
        Assert.Null(SingleInstance.TryStart(name, TimeSpan.Zero)); // Its data is still in use.
        first.Dispose();
        Assert.True(start.Join(TimeSpan.FromSeconds(9)));
        Assert.NotNull(second);
        second!.Dispose();
    }

    [Fact]
    public void An_app_with_other_rights_counts_as_running()
    {
        var name = "FastDownloadLink-test-" + Guid.NewGuid().ToString("N");
        var user = WindowsIdentity.GetCurrent().User!;
        var security = new MutexSecurity();
        security.AddAccessRule(new MutexAccessRule(user, MutexRights.FullControl, AccessControlType.Deny));
        using var other = new Mutex(false, @"Global\" + name + "-" + user.Value, out _, security);
        Assert.Null(SingleInstance.TryStart(name, TimeSpan.Zero));
    }

    [Fact]
    public void A_second_start_activates_the_first()
    {
        var name = "FastDownloadLink-test-" + Guid.NewGuid().ToString("N");
        using (var first = SingleInstance.TryStart(name))
        {
            Assert.NotNull(first);
            using var activated = new AutoResetEvent(false);
            first!.Activated += () => activated.Set();
            for (var i = 0; i < 2; i++)
            {
                Assert.Null(SingleInstance.TryStart(name));
                Assert.True(activated.WaitOne(TimeSpan.FromSeconds(5)), "Start " + i);
            }
        }

        using var again = SingleInstance.TryStart(name);
        Assert.NotNull(again);
    }
}
