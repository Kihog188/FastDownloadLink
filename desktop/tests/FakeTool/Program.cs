using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Threading;

namespace FakeTool;

/// <summary>The first argument selects what to do; option lists of the real programs are recognised as well.</summary>
internal static class Program
{
    private static readonly string Self = Assembly.GetExecutingAssembly().Location;

    private static int Main(string[] args)
    {
        var output = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)) { AutoFlush = true };
        Console.SetOut(output);
        Console.SetError(new StreamWriter(Console.OpenStandardError(), new UTF8Encoding(false)) { AutoFlush = true });

        switch (args.FirstOrDefault())
        {
            case "--version":
            case "-version":
            case "i":
                if (File.Exists(Path.Combine(Path.GetDirectoryName(Self)!, "broken.txt"))) return Fail("broken", 1);
                Console.WriteLine("1.0");
                return 0;
            case "e":
                return SevenZip(args);
            case "args":
                foreach (var arg in args.Skip(1)) Console.WriteLine(Convert.ToBase64String(Encoding.UTF8.GetBytes(arg)));
                return 0;
            case "echo":
                Console.WriteLine(args[1]);
                Console.Error.WriteLine(args[1]);
                Console.WriteLine(Environment.CurrentDirectory);
                return int.Parse(args[2], CultureInfo.InvariantCulture);
            case "stdin":
                Console.WriteLine(Console.OpenStandardInput().ReadByte());
                return 0;
            case "flood":
                for (var i = 0; i < int.Parse(args[1], CultureInfo.InvariantCulture); i++)
                {
                    Console.Error.WriteLine("err " + i + new string('.', 200));
                    Console.WriteLine("out " + i + new string('.', 200));
                }

                return 0;
            case "tree":
                Tree(args[1], int.Parse(args[2], CultureInfo.InvariantCulture));
                return 0;
            case "orphan":
                Start("tree", args[1], "0");
                WaitFor(Path.Combine(args[1], "0.pid"));
                Console.WriteLine("done");
                return 0;
            default:
                return args.Contains("-J") || args.Contains("-o") ? YtDlp(args) : Fail("unknown arguments", 64);
        }
    }

    /// <summary>Starts nested processes that never end; each one keeps a file in the folder open.</summary>
    private static void Tree(string directory, int depth)
    {
        using var held = new FileStream(Path.Combine(directory, "media.temp" + depth), FileMode.Create, FileAccess.Write, FileShare.None);
        if (depth > 0)
        {
            Start("tree", directory, (depth - 1).ToString(CultureInfo.InvariantCulture));
            WaitFor(Path.Combine(directory, depth - 1 + ".pid"));
        }

        // Moved into place, so whoever sees the file can also read it.
        var pid = Path.Combine(directory, depth + ".pid");
        File.WriteAllText(pid + ".new", Process.GetCurrentProcess().Id.ToString(CultureInfo.InvariantCulture));
        File.Move(pid + ".new", pid);
        Console.WriteLine("running " + depth);
        Thread.Sleep(Timeout.Infinite);
    }

    private static void Start(params string[] args)
    {
        var quoted = string.Join(" ", args.Select(arg => "\"" + arg + "\""));
        Process.Start(new ProcessStartInfo(Self, quoted) { UseShellExecute = false })!.Dispose();
    }

    private static void WaitFor(string path)
    {
        for (var i = 0; i < 500 && !File.Exists(path); i++) Thread.Sleep(10);
    }

    private static int SevenZip(string[] args)
    {
        var directory = args.Single(arg => arg.StartsWith("-o", StringComparison.Ordinal)).Substring(2);
        foreach (var name in args.Where(arg => arg.EndsWith(".exe", StringComparison.Ordinal))) File.Copy(Self, Path.Combine(directory, name));
        return 0;
    }

    /// <summary>The last part of the URL, or the content of the saved info file, selects the behaviour.</summary>
    private static int YtDlp(string[] args)
    {
        var saved = Array.IndexOf(args, "--load-info-json");
        var mode = saved >= 0 ? "saved-" + File.ReadAllText(args[saved + 1]) : args[args.Length - 1].Split('/').Last().Split('?')[0];
        var fast = args.Contains("--extractor-args");
        if (args.Contains("-J"))
        {
            switch (mode)
            {
                case "refused":
                    return Fail("ERROR: [youtube] 1: Unable to extract data with the " + (fast ? "fast" : "default") + " client", 1);
                case "default-only" or "slow-default" when fast:
                    return Fail("ERROR: [youtube] 1: No video formats found!", 1);
                case "no-formats" when fast:
                    Console.WriteLine("{\"id\":\"1\",\"title\":\"Phim ngắn\",\"extractor_key\":\"Youtube\",\"formats\":"
                        + "[{\"format_id\":\"sb0\",\"ext\":\"mhtml\",\"vcodec\":\"none\",\"acodec\":\"none\"}]}");
                    return 0;
                case "ok":
                case "default-only":
                case "no-formats":
                case "slow-default":
                    if (mode == "slow-default") Thread.Sleep(4000);
                    Console.WriteLine("stray line");
                    Console.WriteLine(
                        "{\"id\":\"1\",\"title\":\"Phim ngắn\",\"extractor_key\":\"Youtube\",\"formats\":"
                        + "[{\"format_id\":\"18\",\"ext\":\"mp4\",\"vcodec\":\"avc1\",\"acodec\":\"mp4a\",\"width\":640,\"height\":360}]}");
                    return 0;
                case "playlist":
                    Console.WriteLine("{\"_type\":\"playlist\",\"id\":\"1\",\"entries\":[]}");
                    return 0;
                default:
                    return Fail("ERROR: [youtube] 1: Private video. See https://example.com/watch?token=secret", 1);
            }
        }

        File.AppendAllText("runs.log", mode + (fast ? " fast" : "") + "\n");
        switch (mode)
        {
            case "default-only" when fast:
                return Fail("ERROR: unable to download video data: HTTP Error 403: Forbidden", 1);
            case "ok":
            case "default-only":
            case "saved-good":
                for (var i = 0; i <= 200; i++) Console.WriteLine("[download]  " + i / 2 + "." + i % 2 * 5 + "% of 10.00MiB at 1.00MiB/s ETA 00:05");
                Console.WriteLine("[Merger] Merging formats into \"media.mp4\"");
                Console.WriteLine("[FixupM4a] again");
                File.WriteAllText("media.f140.m4a", "part");
                File.WriteAllText("media.mp4", mode);
                return 0;
            case "mkv":
                // Like the real program: an existing result is not made again.
                if (!File.Exists("media.mkv")) File.WriteAllText("media.mkv", "complete");
                File.Delete("media.mp4");
                return 0;
            case "nothing":
                return 0;
            case "page":
                File.WriteAllText("media.unknown_video", "<html>captcha</html>");
                return 0;
            case "page-as-video":
                File.WriteAllText("media.mp4", "{\"error\":1}");
                return 0;
            case "merging":
                File.WriteAllText("media.f137.mp4", "video");
                Console.WriteLine("[Merger] Merging formats into \"media.mp4\"");
                Tree(Environment.CurrentDirectory, 1);
                return 0;
            case "saved-full":
                return Fail("ERROR: unable to write data: [Errno 28] No space left on device", 1);
            default:
                return Fail("ERROR: unable to download video data: HTTP Error 403: Forbidden", 1);
        }
    }

    private static int Fail(string message, int exitCode)
    {
        Console.Error.WriteLine(message);
        return exitCode;
    }
}
