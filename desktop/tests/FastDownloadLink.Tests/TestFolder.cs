using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using FastDownloadLink.Core.Storage;
using Xunit;

namespace FastDownloadLink.Tests;

/// <summary>A new folder with spaces and Vietnamese characters in its path.</summary>
internal sealed class TestFolder : IDisposable
{
    public TestFolder() => Directory.CreateDirectory(Path);

    public string Path { get; } =
        System.IO.Path.Combine(System.IO.Path.GetTempPath(), "Thư mục tải về " + Guid.NewGuid().ToString("N").Substring(0, 8));

    public string Combine(params string[] parts) => System.IO.Path.Combine(new[] { Path }.Concat(parts).ToArray());

    public string[] Names() => new DirectoryInfo(Path).GetFileSystemInfos().Select(info => info.Name).OrderBy(name => name, StringComparer.Ordinal).ToArray();

    public void Dispose() => WorkDirectory.DeleteAsync(Path).Wait();
}

internal static class FakeTools
{
    public static string Exe { get; } = System.IO.Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "FakeTool.exe");

    public static async Task UntilAsync(Func<bool> condition)
    {
        var waited = Stopwatch.StartNew();
        while (!condition())
        {
            Assert.True(waited.Elapsed < TimeSpan.FromSeconds(20), "Timed out");
            await Task.Delay(10);
        }
    }

    public static bool IsRunning(int processId)
    {
        try
        {
            using var process = Process.GetProcessById(processId);
            return !process.HasExited;
        }
        catch (ArgumentException)
        {
            return false;
        }
    }
}
