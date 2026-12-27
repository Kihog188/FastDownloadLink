using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Formats;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using FastDownloadLink.Core.Queue;
using FastDownloadLink.Core.Storage;
using Newtonsoft.Json.Linq;
using Xunit;
using static FastDownloadLink.Tests.SharedCases;

namespace FastDownloadLink.Tests;

/// <summary>Runs every file of <c>testdata/</c> against the Core library.</summary>
public class SharedCaseTests
{
    [Theory, SharedCases("parse-link")]
    public void Parse_link(string culture, string name) => Run("parse-link", culture, name, input =>
        LinkParser.Parse((string)input["text"]!, (bool)input["fromShare"]!) switch
        {
            LinkParseResult.Valid r => new JObject
            {
                ["result"] = "VALID",
                ["sourceUrl"] = r.SourceUrl,
                ["normalizedUrl"] = r.NormalizedUrl,
                ["platform"] = Neutral(r.Platform),
                ["target"] = new JObject { ["kind"] = Neutral(r.Target.Kind), ["value"] = r.Target.Value },
            },
            LinkParseResult.PlaylistNotSupported r => new JObject
            {
                ["result"] = "PLAYLIST_NOT_SUPPORTED",
                ["sourceUrl"] = r.SourceUrl,
            },
            LinkParseResult.Unsupported r => new JObject
            {
                ["result"] = "UNSUPPORTED",
                ["sourceUrl"] = r.SourceUrl,
                ["platform"] = Neutral(r.Platform),
            },
            LinkParseResult.NoUrlFound => new JObject { ["result"] = "NO_URL_FOUND" },
            LinkParseResult.Invalid => new JObject { ["result"] = "INVALID" },
            _ => null,
        });

    [Theory, SharedCases("archive-names")]
    public void Archive_names(string culture, string name) => Run("archive-names", culture, name, input =>
    {
        var fileName = (string)input["name"]!;
        var type = ArchiveNames.TypeOf(fileName, (string)input["mimeType"]!);
        if (type == null) return new JObject { ["type"] = null };
        var (stem, suffix) = ArchiveNames.Split(fileName);
        return new JObject { ["type"] = type, ["stem"] = stem, ["suffix"] = suffix };
    });

    [Theory, SharedCases("archive-folders")]
    public void Archive_folders(string culture, string name) => Run("archive-folders", culture, name, input =>
    {
        var fileName = (string)input["name"]!;
        var existing = Strings(input["existing"]);
        string PathIn(string? folder) => folder == null ? fileName : folder + "/" + fileName;
        return PathIn(FileNames.ArchiveSubfolder(folder => existing.Contains(PathIn(folder))));
    });

    [Theory, SharedCases("file-names")]
    public void File_names(string culture, string name) => Run("file-names", culture, name, input =>
    {
        var ext = (string?)input["ext"] ?? "";
        switch ((string?)input["function"])
        {
            case "baseName":
                return FileNames.BaseName((string)input["title"]!, ToChoice(input["choice"])!, ext);
            case "unique":
                var existing = Strings(input["existing"]);
                return FileNames.Unique((string)input["base"]!, ext, existing.Contains);
            case "savedExtension":
                return FileNames.SavedExtension(ext);
            case "isAudioOutput":
                return FileNames.IsAudioOutput(ToChoice(input["choice"])!, ext);
            case "qualityLabel":
                return FileNames.QualityLabel(ToChoice(input["choice"])!);
            default:
                throw new ArgumentException("unknown function");
        }
    });

    [Theory, SharedCases("progress-lines")]
    public void Progress_lines(string culture, string name) => Run("progress-lines", culture, name, input =>
    {
        var line = ProgressLineParser.Parse((string)input!);
        if (line.Kind != ProgressLineKind.Progress) return new JObject { ["kind"] = Neutral(line.Kind) };
        // Written like in the source text: 45.3 instead of the nearest double of a float, 100 instead of 100.0.
        var percent = JToken.Parse(line.Percent.ToString("0.###", CultureInfo.InvariantCulture));
        return new JObject
        {
            ["kind"] = "PROGRESS",
            ["percent"] = percent,
            ["totalBytes"] = line.TotalBytes,
            ["bytesPerSecond"] = line.BytesPerSecond,
            ["etaSeconds"] = line.EtaSeconds,
            ["downloadedBytes"] = line.DownloadedBytes,
        };
    });

    [Theory, SharedCases("ytdlp-errors")]
    public void Ytdlp_errors(string culture, string name) => Run("ytdlp-errors", culture, name, input =>
        Neutral(YtDlpErrorMapper.Map((string?)input["message"], (bool)input["rateLimitSignals"]!)));

    [Theory, SharedCases("ytdlp-args")]
    public void Ytdlp_args(string culture, string name) => Run("ytdlp-args", culture, name, input =>
        new JArray((string?)input["function"] switch
        {
            "infoOptions" => YtDlpArgs.InfoOptions(),
            "downloadOptions" => YtDlpArgs.DownloadOptions(),
            "formatOptions" => YtDlpArgs.FormatOptions(
                ToChoice(input["choice"])!, (bool)input["directFile"]!, ToEnum<VideoContainer>(input["container"])),
            _ => throw new ArgumentException("unknown function"),
        }));

    [Theory, SharedCases("extraction-attempts")]
    public void Extraction_attempts(string culture, string name) => Run("extraction-attempts", culture, name, input =>
    {
        switch ((string?)input["function"])
        {
            case "options":
                return new JArray(ExtractionAttempts.ForUrl((string)input["url"]!).Select(attempt => new JArray(attempt.Options)));
            case "anotherClientMayHelp":
                var message = (string)input["message"]!;
                return ExtractionAttempts.AnotherClientMayHelp(new AppException(YtDlpErrorMapper.Map(message), message));
            default:
                throw new ArgumentException("unknown function");
        }
    });

    [Theory, SharedCases("format-options")]
    public void Format_options(string culture, string name) => Run("format-options", culture, name, input =>
    {
        var info = new MediaInfo(
            "id", "Generic", "https://example.com/x", Platform.Other, "t", null, null,
            durationSeconds: (long?)input["durationSeconds"],
            formats: input["formats"]!.Select(f => new MediaFormat(
                (string)f["id"]!,
                (string)f["ext"]!,
                (int?)f["height"],
                (string?)f["videoCodec"],
                (string?)f["audioCodec"],
                (long?)f["sizeBytes"],
                (double?)f["bitrateKbps"])).ToList(),
            directFile: (bool)input["directFile"]!,
            fileSizeBytes: (long?)input["fileSizeBytes"],
            archiveType: (string?)input["archiveType"]);
        var options = FormatOptionsBuilder.Build(info, ToChoice(input["lastChoice"]));
        return new JObject
        {
            ["video"] = new JArray(options.Video.Select(Option)),
            ["audio"] = new JArray(options.Audio.Select(Option)),
            ["file"] = options.File == null ? JValue.CreateNull() : Option(options.File),
            ["preselected"] = Neutral(options.Preselected),
        };
    });

    [Theory, SharedCases("pixeldrain-errors")]
    public void Pixeldrain_errors(string culture, string name) => Run("pixeldrain-errors", culture, name, input =>
        Neutral(PixeldrainErrors.CodeFor(new PixeldrainFailure((int)input["httpCode"]!, (string?)input["value"], null))));

    [Theory, SharedCases("queue-rules")]
    public void Queue_rules(string culture, string name) => Run("queue-rules", culture, name, input =>
    {
        var items = input["items"]!.Select(Item).ToList();
        return (string?)input["function"] switch
        {
            "next" => new JObject
            {
                ["next"] = QueueRules.NextQueued(items)?.Id,
                ["runnablePending"] = QueueRules.RunnablePendingCount(items),
            },
            "retry" => new JArray(QueueRules.ItemsToRequeue(items, (long)input["id"]!)),
            _ => throw new ArgumentException("unknown function"),
        };
    });

    [Theory, SharedCases("queue-transitions")]
    public void Queue_transitions(string culture, string name) => Run("queue-transitions", culture, name, input =>
    {
        var from = ToEnum<DownloadStatus>(input);
        return new JArray(Enum.GetValues(typeof(DownloadStatus)).Cast<DownloadStatus>()
            .Where(to => QueueRules.CanChange(from, to))
            // Only the desktop queue sends a running item back, see QueueRulesTests.
            .Where(to => !(from == DownloadStatus.Downloading && to == DownloadStatus.Queued))
            .Select(to => Neutral(to)));
    });

    [Theory, SharedCases("container-sniffer")]
    public void Container_sniffer(string culture, string name) => Run("container-sniffer", culture, name, input =>
    {
        var hex = (string)input!;
        var bytes = Enumerable.Range(0, hex.Length / 2).Select(i => Convert.ToByte(hex.Substring(i * 2, 2), 16)).ToArray();
        return ContainerSniffer.Sniff(bytes);
    });

    [Fact]
    public void Every_shared_file_has_a_test()
    {
        var tested = typeof(SharedCaseTests).GetMethods()
            .Select(method => method.Name.Replace('_', '-').ToLowerInvariant());
        var folder = System.IO.Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "testdata");
        var files = System.IO.Directory.GetFiles(folder, "*.json").Select(System.IO.Path.GetFileNameWithoutExtension);
        Assert.Empty(files.Except(tested));
    }

    private static HashSet<string> Strings(JToken? array) => new(array!.Select(s => (string)s!), StringComparer.Ordinal);

    private static JObject Option(FormatOption option) => new()
    {
        ["choice"] = Neutral(option.Choice),
        ["estimatedBytes"] = option.EstimatedBytes,
    };

    private static DownloadItem Item(JToken token) => new()
    {
        Id = (long)token["id"]!,
        Platform = ToEnum<Platform>(token["platform"]),
        Status = ToEnum<DownloadStatus>(token["status"]),
        ErrorCode = token["errorCode"]!.Type == JTokenType.Null ? null : ToEnum<ErrorCode>(token["errorCode"]),
    };
}
