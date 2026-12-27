using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Text.RegularExpressions;
using FastDownloadLink.Core.Links;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Net;
using FastDownloadLink.Core.Storage;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Pixeldrain;

/// <summary>
/// Pure mapping from Pixeldrain API bodies to the model. Every failure is an <see cref="AppException"/> with a log
/// detail.
/// </summary>
internal static class PixeldrainMapper
{
    /// <summary>Together with the file id this identifies files that were already downloaded.</summary>
    public const string ExtractorKey = "Pixeldrain";

    public const string BaseUrl = "https://pixeldrain.com";

    /// <summary>Ids end up in URLs and file names: only plain alphanumeric ids are accepted.</summary>
    private static readonly Regex ValidId = new(@"\A[A-Za-z0-9]+\z", RegexOptions.CultureInvariant);

    private static readonly Dictionary<string, string> MimeExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ["video/mp4"] = "mp4",
        ["video/x-matroska"] = "mkv",
        ["video/webm"] = "webm",
        ["video/quicktime"] = "mov",
        ["audio/mpeg"] = "mp3",
        ["audio/mp4"] = "m4a",
        ["audio/ogg"] = "ogg",
        ["audio/flac"] = "flac",
        ["audio/wav"] = "wav",
        ["video/x-m4v"] = "m4v",
        ["video/x-msvideo"] = "avi",
        ["video/x-flv"] = "flv",
        ["video/3gpp"] = "3gp",
        ["video/mp2t"] = "ts",
        ["video/mpeg"] = "mpg",
        ["video/x-ms-wmv"] = "wmv",
        ["audio/x-m4a"] = "m4a",
        ["audio/aac"] = "aac",
        ["audio/x-flac"] = "flac",
        ["audio/x-wav"] = "wav",
        ["audio/opus"] = "opus",
        ["audio/mp3"] = "mp3",
        ["audio/webm"] = "weba",
        ["audio/x-matroska"] = "mka",
        ["audio/x-ms-wma"] = "wma",
        ["audio/aiff"] = "aiff",
        ["audio/x-aiff"] = "aiff",
        ["audio/ac3"] = "ac3",
        ["audio/amr"] = "amr",
        ["audio/x-ape"] = "ape",
        ["audio/x-wavpack"] = "wv",
        ["video/ogg"] = "ogv",
        ["video/vnd.rn-realvideo"] = "rmvb",
    };

    /// <exception cref="AppException">
    /// UnsupportedFile (neither media nor archive) or RateLimited (download refused).
    /// </exception>
    public static MediaInfo File(PixeldrainFileDto dto)
    {
        if (!HasValidId(dto)) throw new AppException(ErrorCode.Unknown, "pixeldrain file has an invalid id");
        if (!IsSupported(dto))
        {
            throw new AppException(ErrorCode.UnsupportedFile, "pixeldrain file=" + dto.Id + " mime=" + dto.MimeType);
        }

        if (!IsDownloadable(dto)) throw new AppException(ErrorCode.RateLimited, LimitDetail(dto));
        return ToMediaInfo(dto);
    }

    /// <summary>
    /// Keeps downloadable video and audio files and every archive, in API order. An archive that cannot be downloaded
    /// stays visible as unavailable, because one missing part makes a whole set useless. Entries with a malformed id
    /// are dropped and a repeated id keeps its first occurrence.
    /// </summary>
    /// <exception cref="AppException">
    /// NoMediaInList, RateLimited (supported files present but none downloadable), or PrivateOrRemoved when the body
    /// says <c>success: false</c>.
    /// </exception>
    public static LinkContent List(PixeldrainListDto dto, string requestedId)
    {
        if (!dto.Success) throw Failure(new PixeldrainFailure(200, "not_found", null), "list=" + requestedId);
        var supported = dto.Files
            .Where(file => HasValidId(file) && IsSupported(file))
            .GroupBy(file => file.Id, StringComparer.Ordinal)
            .Select(group => group.First())
            .ToList();
        if (supported.Count == 0)
        {
            var count = dto.Files.Count.ToString(CultureInfo.InvariantCulture);
            throw new AppException(ErrorCode.NoMediaInList, "pixeldrain list=" + requestedId + " files=" + count);
        }

        if (!supported.Any(IsDownloadable))
        {
            throw new AppException(ErrorCode.RateLimited, "pixeldrain list=" + requestedId + " " + LimitDetail(supported[0]));
        }

        var items = supported.Where(file => IsDownloadable(file) || ArchiveType(file) != null).Select(ToMediaInfo).ToList();
        if (items.Count == 1) return new LinkContent.Single(items[0]);
        var listId = ValidId.IsMatch(dto.Id) ? dto.Id : requestedId;
        var title = string.IsNullOrWhiteSpace(dto.Title) ? listId : dto.Title;
        return new LinkContent.FileList(new MediaList(listId, title, Platform.Pixeldrain, items));
    }

    /// <summary>
    /// A refused metadata request. Nothing is queued yet, so a locked file is reported like any other limit.
    /// </summary>
    public static AppException Failure(PixeldrainFailure failure, string what)
    {
        var code = PixeldrainErrors.CodeFor(failure);
        var http = failure.HttpCode.ToString(CultureInfo.InvariantCulture);
        return new AppException(
            code == ErrorCode.FileLocked ? ErrorCode.RateLimited : code,
            "pixeldrain " + what + " http=" + http + " value=" + failure.Value + " message=" + failure.Message);
    }

    /// <summary>
    /// Transport and parsing failures of a metadata request. The caller handles its own cancellation first: a
    /// cancellation that arrives here is an expired time limit.
    /// </summary>
    public static AppException Exception(Exception e, string what)
    {
        if (e is AppException known) return known;
        if (e is TransferException transfer) return new AppException(transfer.Code, "pixeldrain " + what + " " + e.Message, e);
        var code = e switch
        {
            OperationCanceledException or TimeoutException => ErrorCode.Timeout,
            HttpRequestException or IOException => ErrorCode.Network,
            _ => ErrorCode.Unknown,
        };
        var kind = e is JsonException ? "bad body" : e.GetType().Name;
        return new AppException(code, "pixeldrain " + what + " " + kind + ": " + e.Message, e);
    }

    /// <summary>
    /// The href is relative to the API root. Absolute values are kept only when they point to https://pixeldrain.com.
    /// </summary>
    internal static string? ThumbnailUrl(string href)
    {
        if (href.StartsWith(BaseUrl + "/", StringComparison.Ordinal)) return href;
        var relative = href.StartsWith("/", StringComparison.Ordinal) && !href.StartsWith("//", StringComparison.Ordinal);
        return relative ? BaseUrl + "/api" + href : null;
    }

    private static bool HasValidId(PixeldrainFileDto dto) => ValidId.IsMatch(dto.Id);

    /// <summary>Decided by the name the file will have on disk, where invisible characters are gone.</summary>
    private static string? ArchiveType(PixeldrainFileDto dto) => ArchiveNames.TypeOf(FileNames.Clean(dto.Name), dto.MimeType);

    private static bool IsVideo(PixeldrainFileDto dto) => dto.MimeType.StartsWith("video/", StringComparison.OrdinalIgnoreCase);

    private static bool IsAudio(PixeldrainFileDto dto) => dto.MimeType.StartsWith("audio/", StringComparison.OrdinalIgnoreCase);

    private static bool IsSupported(PixeldrainFileDto dto) => ArchiveType(dto) != null || IsMedia(dto);

    /// <summary>
    /// The MIME type comes from whoever uploaded the file. A name that says it is a program, such as "clip.exe", wins.
    /// Anything else after the last dot can be part of the title: "Show.S01E02".
    /// </summary>
    private static bool IsMedia(PixeldrainFileDto dto)
    {
        if (!IsVideo(dto) && !IsAudio(dto)) return false;
        return !MediaExtensions.IsProgram(FileNames.ExtensionOf(FileNames.Clean(dto.Name)));
    }

    private static bool IsDownloadable(PixeldrainFileDto dto) => dto.CanDownload && dto.Availability.Length == 0;

    private static string LimitDetail(PixeldrainFileDto dto) =>
        "pixeldrain file=" + dto.Id +
        " can_download=" + (dto.CanDownload ? "true" : "false") +
        " availability=" + dto.Availability +
        " message=" + dto.AvailabilityMessage;

    private static MediaInfo ToMediaInfo(PixeldrainFileDto dto)
    {
        var archiveType = ArchiveType(dto);
        var page = BaseUrl + "/u/" + dto.Id;
        long? size = dto.Size > 0 ? dto.Size : null;
        return new MediaInfo(
            id: dto.Id,
            extractorKey: ExtractorKey,
            webpageUrl: page,
            platform: Platform.Pixeldrain,
            title: Title(dto, archiveType != null),
            uploader: null,
            thumbnailUrl: archiveType != null ? null : ThumbnailUrl(dto.ThumbnailHref),
            durationSeconds: null,
            formats: archiveType != null ? Array.Empty<MediaFormat>() : new[] { SourceFormat(dto, size) },
            directFile: true,
            fileSizeBytes: size,
            canonicalUrl: page,
            engineUrl: BaseUrl + "/api/file/" + dto.Id,
            archiveType: archiveType,
            available: IsDownloadable(dto),
            fileName: archiveType != null ? ArchiveFileName(dto) : MediaFileName(dto));
    }

    private static string? ArchiveFileName(PixeldrainFileDto dto) => string.IsNullOrWhiteSpace(dto.Name) ? null : dto.Name;

    /// <summary>The name at the source, completed with the id and the extension of the MIME type where it has no media extension.</summary>
    private static string MediaFileName(PixeldrainFileDto dto)
    {
        var name = FileNames.Clean(dto.Name);
        var ext = FileNames.ExtensionOf(name);
        if (string.IsNullOrWhiteSpace(name.Substring(0, name.Length - (ext.Length == 0 ? 0 : ext.Length + 1)))) name = dto.Id + name.Trim();
        if (MediaExtensions.IsMedia(ext)) return name;
        var fromMime = MimeExtension(dto);
        return fromMime.Length == 0 ? name : name + "." + fromMime;
    }

    private static string MimeExtension(PixeldrainFileDto dto) =>
        MimeExtensions.TryGetValue(dto.MimeType.Split(';')[0].Trim(), out var ext) ? ext : "";

    private static MediaFormat SourceFormat(PixeldrainFileDto dto, long? size)
    {
        var ext = MediaExtensionOf(dto.Name);
        if (ext.Length == 0) ext = MimeExtension(dto);
        return new MediaFormat(
            formatId: "original",
            ext: ext,
            height: null,
            videoCodec: IsVideo(dto) ? "unknown" : null,
            audioCodec: "unknown",
            fileSizeBytes: size,
            bitrateKbps: null);
    }

    /// <summary>An archive keeps its exact name. A media file loses a video or audio extension, nothing else.</summary>
    private static string Title(PixeldrainFileDto dto, bool isArchive)
    {
        var name = dto.Name;
        if (!isArchive)
        {
            var ext = MediaExtensionOf(name);
            if (ext.Length > 0) name = name.Substring(0, name.Length - ext.Length - 1);
            name = name.Trim();
        }

        return string.IsNullOrWhiteSpace(name) ? dto.Id : name;
    }

    /// <summary>Lower-case, empty when the name does not end with a video or audio extension.</summary>
    private static string MediaExtensionOf(string name)
    {
        var ext = name.Substring(name.LastIndexOf('.') + 1).ToLowerInvariant();
        var hasDot = ext.Length < name.Length;
        return hasDot && MediaExtensions.IsMedia(ext) ? ext : "";
    }
}
