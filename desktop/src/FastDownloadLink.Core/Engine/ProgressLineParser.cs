using System;
using System.Globalization;
using System.Linq;
using System.Text.RegularExpressions;

namespace FastDownloadLink.Core.Engine;

public enum ProgressLineKind
{
    Other,
    Progress,

    /// <summary>ffmpeg is merging, extracting or repackaging.</summary>
    Processing,
}

public sealed class ProgressLine
{
    internal static readonly ProgressLine Other = new(ProgressLineKind.Other);
    internal static readonly ProgressLine Processing = new(ProgressLineKind.Processing);

    private ProgressLine(ProgressLineKind kind) => Kind = kind;

    internal ProgressLine(float percent, long? totalBytes, long? bytesPerSecond, long? etaSeconds)
        : this(ProgressLineKind.Progress)
    {
        Percent = percent;
        TotalBytes = totalBytes;
        BytesPerSecond = bytesPerSecond;
        EtaSeconds = etaSeconds;
    }

    public ProgressLineKind Kind { get; }

    /// <summary>0..100, only for <see cref="ProgressLineKind.Progress"/>.</summary>
    public float Percent { get; }

    public long? TotalBytes { get; }

    public long? BytesPerSecond { get; }

    public long? EtaSeconds { get; }

    public long? DownloadedBytes => TotalBytes == null ? null : (long)(TotalBytes.Value * (Percent / 100.0));
}

/// <summary>Parses the stdout lines of yt-dlp when it runs with <c>--newline</c>.</summary>
public static class ProgressLineParser
{
    private const string Size = @"([0-9]+(?:\.[0-9]+)?)\s*([KMGTP]?i?B)";

    private static readonly string[] ProcessingPrefixes =
    {
        "[Merger]",
        "[ExtractAudio]",
        "[Fixup", // FixupM3u8, FixupM4a, FixupStretched…
        "[VideoRemuxer]",
        "[VideoConvertor]",
        "[ffmpeg]",
    };

    private static readonly Regex PercentPattern = new(@"\A\[download\]\s+([0-9]+(?:\.[0-9]+)?)%", RegexOptions.CultureInvariant);
    private static readonly Regex TotalPattern = new(@"\bof\s+~?\s*" + Size + @"\b", RegexOptions.CultureInvariant);
    private static readonly Regex SpeedPattern = new(@"\bat\s+" + Size + "/s", RegexOptions.CultureInvariant);
    private static readonly Regex EtaPattern = new(@"\bETA\s+([0-9]+(?::[0-9]+){0,2})\b", RegexOptions.CultureInvariant);

    public static ProgressLine Parse(string rawLine)
    {
        var line = rawLine.Trim();
        if (ProcessingPrefixes.Any(prefix => line.StartsWith(prefix, StringComparison.Ordinal))) return ProgressLine.Processing;

        var percentMatch = PercentPattern.Match(line);
        if (!percentMatch.Success) return ProgressLine.Other;
        var percent = float.Parse(percentMatch.Groups[1].Value, NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture);
        return new ProgressLine(
            Math.Min(percent, 100f),
            ToBytes(TotalPattern.Match(line)),
            ToBytes(SpeedPattern.Match(line)),
            ToSeconds(EtaPattern.Match(line)));
    }

    private static long? ToBytes(Match match)
    {
        if (!match.Success) return null;
        var value = double.Parse(match.Groups[1].Value, NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture);
        double? multiplier = match.Groups[2].Value switch
        {
            "B" => 1.0,
            "KiB" => 1024.0,
            "MiB" => 1024.0 * 1024,
            "GiB" => 1024.0 * 1024 * 1024,
            "TiB" => 1024.0 * 1024 * 1024 * 1024,
            "PiB" => 1024.0 * 1024 * 1024 * 1024 * 1024,
            "KB" => 1e3,
            "MB" => 1e6,
            "GB" => 1e9,
            "TB" => 1e12,
            "PB" => 1e15,
            _ => null,
        };
        return multiplier == null ? null : (long)(value * multiplier.Value);
    }

    /// <summary>"05" is 5, "01:05" is 65, "1:02:03" is 3723.</summary>
    private static long? ToSeconds(Match match)
    {
        if (!match.Success) return null;
        long seconds = 0;
        foreach (var part in match.Groups[1].Value.Split(':'))
        {
            if (!long.TryParse(part, NumberStyles.None, CultureInfo.InvariantCulture, out var value)) return null;
            seconds = seconds * 60 + value;
        }

        return seconds;
    }
}
