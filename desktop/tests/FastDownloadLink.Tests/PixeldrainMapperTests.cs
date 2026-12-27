using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Threading.Tasks;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Pixeldrain;
using Newtonsoft.Json;
using Xunit;

namespace FastDownloadLink.Tests;

public class PixeldrainMapperTests
{
    private const string ListId = "ListId01";

    private static PixeldrainFileDto FileSample(string file) => PixeldrainResponse<PixeldrainFileDto>.Parse(200, SharedCases.Sample(file)).Body!;

    private static PixeldrainListDto ListSample(string file) => PixeldrainResponse<PixeldrainListDto>.Parse(200, SharedCases.Sample(file)).Body!;

    private static PixeldrainFileDto Dto(
        string id, string name = "clip.mp4", string mime = "video/mp4", bool canDownload = true, string availability = "") => new()
    {
        Id = id,
        Name = name,
        Size = 100,
        MimeType = mime,
        CanDownload = canDownload,
        Availability = availability,
        ThumbnailHref = "/file/" + id + "/thumbnail",
    };

    private static LinkContent List(params PixeldrainFileDto[] files) =>
        PixeldrainMapper.List(new PixeldrainListDto { Id = ListId, Title = "Sample list", Files = files.ToList() }, ListId);

    private static MediaList FileList(params PixeldrainFileDto[] files) => Assert.IsType<LinkContent.FileList>(List(files)).List;

    private static AppException Fails(ErrorCode code, Action action)
    {
        var error = Assert.Throws<AppException>(action);
        Assert.Equal(code, error.Code);
        return error;
    }

    [Fact]
    public void Video_file()
    {
        var info = PixeldrainMapper.File(FileSample("pixeldrain-file-info.json"));
        Assert.Equal("AbCd1234", info.Id);
        Assert.Equal("Pixeldrain", info.ExtractorKey);
        Assert.Equal(Platform.Pixeldrain, info.Platform);
        Assert.Equal("01.01 Sample clip (A)", info.Title);
        Assert.Equal(170_917_416, info.FileSizeBytes);
        Assert.Equal("https://pixeldrain.com/api/file/AbCd1234/thumbnail", info.ThumbnailUrl);
        Assert.Equal("https://pixeldrain.com/u/AbCd1234", info.WebpageUrl);
        Assert.Equal("https://pixeldrain.com/u/AbCd1234", info.CanonicalUrl);
        Assert.Equal("https://pixeldrain.com/api/file/AbCd1234", info.EngineUrl);
        Assert.True(info.DirectFile && info.Available);
        Assert.Equal(ContentKind.Media, info.Kind);
        var format = Assert.Single(info.Formats);
        Assert.Equal("original", format.FormatId);
        Assert.Equal("mp4", format.Ext);
        Assert.Null(format.Height);
        Assert.True(format.HasVideo && format.HasAudio);
        Assert.Equal(170_917_416, format.FileSizeBytes);
    }

    [Fact]
    public void Audio_file_loses_an_upper_case_extension()
    {
        var info = PixeldrainMapper.File(FileSample("pixeldrain-file-audio.json"));
        Assert.Equal("Theme song", info.Title);
        var format = Assert.Single(info.Formats);
        Assert.True(!format.HasVideo && format.HasAudio);
        Assert.Equal("mp3", format.Ext);
    }

    [Theory, Cultures]
    public void Archive_keeps_its_full_name(string culture) => TestCultures.Run(culture, () =>
    {
        var info = PixeldrainMapper.File(FileSample("pixeldrain-file-zip.json"));
        Assert.Equal("archive.zip", info.Title);
        Assert.Equal("ZIP", info.ArchiveType);
        Assert.Equal(ContentKind.Archive, info.Kind);
        Assert.Equal(5_000_000, info.FileSizeBytes);
        Assert.Equal("https://pixeldrain.com/api/file/Zip00abc", info.EngineUrl);
        Assert.Null(info.ThumbnailUrl);
        Assert.Empty(info.Formats);

        // The name decides before the MIME type; surrounding spaces belong to the name.
        Assert.Equal("RAR", PixeldrainMapper.File(Dto("a", " Set.part1.rar", "application/octet-stream")).ArchiveType);
        Assert.Equal(" Set.part1.rar", PixeldrainMapper.File(Dto("a", " Set.part1.rar", "video/mp4")).Title);
    });

    [Fact]
    public void Other_file_types_are_unsupported()
    {
        Fails(ErrorCode.UnsupportedFile, () => PixeldrainMapper.File(Dto("a", "setup.exe", "application/zip")));
        Fails(ErrorCode.UnsupportedFile, () => PixeldrainMapper.File(Dto("a", "notes.pdf", "application/pdf")));
        // A media name alone is not enough.
        Fails(ErrorCode.UnsupportedFile, () => PixeldrainMapper.File(Dto("a", "clip.mp4", "application/octet-stream")));
    }

    [Fact]
    public void Refused_file_is_rate_limited_and_keeps_the_reason_for_the_log()
    {
        var error = Fails(ErrorCode.RateLimited, () => PixeldrainMapper.File(FileSample("pixeldrain-file-limited.json")));
        Assert.Contains("file_rate_limited_captcha_required", error.Detail, StringComparison.Ordinal);
        Assert.Contains("too much bandwidth", error.Detail, StringComparison.Ordinal);
        Fails(ErrorCode.RateLimited, () => PixeldrainMapper.File(Dto("a", availability: "ip_download_limited_captcha_required")));
        Fails(ErrorCode.RateLimited, () => PixeldrainMapper.File(Dto("a", "x.zip", canDownload: false)));
    }

    [Fact]
    public void Title_and_extension()
    {
        MediaInfo File(string name, string mime) => PixeldrainMapper.File(Dto("AbCd1234", name, mime));
        Assert.Equal("Episode 1.2", File("Episode 1.2", "video/x-matroska").Title);
        Assert.Equal("mkv", File("Episode 1.2", "video/x-matroska").Formats[0].Ext);
        Assert.Equal("webm", File("clip", "VIDEO/WEBM; codecs=vp9").Formats[0].Ext);
        Assert.Equal("", File("clip", "video/x-unknown").Formats[0].Ext);
        Assert.Equal("AbCd1234", File(".mp4", "video/mp4").Title);
        Assert.Equal("AbCd1234", File("", "video/mp4").Title);
        Assert.Equal("mp4", File("mp4", "video/x-unknown").Title);
        Assert.Equal("", File("mp4", "video/x-unknown").Formats[0].Ext);
        var empty = Dto("AbCd1234");
        empty.Size = 0;
        Assert.Null(PixeldrainMapper.File(empty).FileSizeBytes);
    }

    [Theory]
    [InlineData("clip.exe")]
    [InlineData("clip.mp4.scr")]
    [InlineData("clip.BAT")]
    [InlineData("clip.lnk")]
    [InlineData("clip.com")]
    [InlineData("clip.msi")]
    [InlineData("clip.PS1")]
    [InlineData("clip.vbs")]
    [InlineData("clip.js")]
    [InlineData("clip.hta")]
    [InlineData("clip.url")]
    [InlineData("clip.exe. ")]
    [InlineData("clip.e\u200Dxe")]
    [InlineData("clip\u202E4pm.exe")]
    public void A_program_that_claims_to_be_media_is_unsupported(string name)
    {
        Fails(ErrorCode.UnsupportedFile, () => PixeldrainMapper.File(Dto("a", name, "video/mp4")));
        Fails(ErrorCode.UnsupportedFile, () => PixeldrainMapper.File(Dto("a", name, "audio/mpeg")));
        Fails(ErrorCode.NoMediaInList, () => List(Dto("a", name)));
    }

    [Theory]
    [InlineData("Tập 1.MKV", "video/mp4", "Tập 1.MKV")]
    [InlineData("clip.wmv", "video/x-ms-wmv", "clip.wmv")]
    [InlineData("clip", "video/webm; codecs=vp9", "clip.webm")]
    [InlineData("Tập 1. Khởi đầu", "video/x-matroska", "Tập 1. Khởi đầu.mkv")]
    [InlineData("Vol 1.2", "audio/flac", "Vol 1.2.flac")]
    [InlineData("Show.S01E02", "video/x-matroska", "Show.S01E02.mkv")]
    [InlineData("Clip.1080p", "video/mp4", "Clip.1080p.mp4")]
    [InlineData("Show.S01E02", "video/x-unknown", "Show.S01E02")]
    [InlineData("clip.rmvb", "video/x-unknown", "clip.rmvb")]
    [InlineData("clip.m2v", "video/mpeg", "clip.m2v")]
    [InlineData("clip.ape", "audio/x-ape", "clip.ape")]
    [InlineData("", "video/mp4", "AbCd1234.mp4")]
    [InlineData("  ", "audio/mpeg", "AbCd1234.mp3")]
    [InlineData(".mp4", "video/mp4", "AbCd1234.mp4")]
    [InlineData("", "video/x-unknown", "AbCd1234")]
    public void Media_file_names_have_an_extension(string name, string mime, string expected) =>
        Assert.Equal(expected, PixeldrainMapper.File(Dto("AbCd1234", name, mime)).FileName);

    [Theory]
    [InlineData("", null)]
    [InlineData("/file/x/thumbnail", "https://pixeldrain.com/api/file/x/thumbnail")]
    [InlineData("https://pixeldrain.com/api/file/x/thumbnail", "https://pixeldrain.com/api/file/x/thumbnail")]
    [InlineData("https://cdn.example/t.png", null)]
    [InlineData("http://pixeldrain.com/api/file/x/thumbnail", null)]
    [InlineData("https://pixeldrain.com.evil.example/t.png", null)]
    [InlineData("https://pixeldrain.com@evil.example/t.png", null)]
    [InlineData("//evil.example/t.png", null)]
    [InlineData("file/x/thumbnail", null)]
    [InlineData("javascript:alert(1)", null)]
    public void Thumbnail_only_from_pixeldrain(string href, string? expected) => Assert.Equal(expected, PixeldrainMapper.ThumbnailUrl(href));

    [Fact]
    public void Invalid_ids()
    {
        Fails(ErrorCode.Unknown, () => PixeldrainMapper.File(Dto("")));
        Fails(ErrorCode.Unknown, () => PixeldrainMapper.File(Dto("a/b")));
        Fails(ErrorCode.Unknown, () => PixeldrainMapper.File(Dto("abc\n")));
        Fails(ErrorCode.NoMediaInList, () => List(Dto(""), Dto("a/b")));
        var list = FileList(Dto("A1"), Dto("A1", "repeat.mp4"), Dto("  "), Dto("../etc"), Dto("Ab-12"), Dto("B2", "second.mp4"));
        Assert.Equal(new[] { "A1", "B2" }, list.Items.Select(i => i.Id));
        Assert.Equal(new[] { "clip", "second" }, list.Items.Select(i => i.Title));
        Assert.IsType<LinkContent.Single>(List(Dto("A1"), Dto("A1")));
    }

    [Fact]
    public void List_with_video_and_archive_keeps_the_api_order()
    {
        var content = PixeldrainMapper.List(ListSample("pixeldrain-list.json"), ListId);
        var list = Assert.IsType<LinkContent.FileList>(content).List;
        Assert.Equal(ListId, list.Id);
        Assert.Equal("Sample list 2024", list.Title);
        // The locked video is hidden, the archive between the two videos is kept.
        Assert.Equal(new[] { "Fi1eAAAA", "Zip0BBBB", "Fi1eDDDD" }, list.Items.Select(i => i.Id));
        Assert.Equal(new[] { "01.01 Sample clip (A)", "extras.zip", "01.02 Sample clip (B)" }, list.Items.Select(i => i.Title));
        Assert.Equal(315_000_000, list.TotalBytes);
        Assert.Equal(3, list.AvailableCount);
        Assert.Equal("https://pixeldrain.com/api/file/Fi1eAAAA/thumbnail", list.ThumbnailUrl);
    }

    [Fact]
    public void Locked_archive_stays_visible_but_does_not_count()
    {
        var list = FileList(
            Dto("P1", "set.part1.rar"),
            Dto("P2", "set.part2.rar", availability: "file_rate_limited_captcha_required", canDownload: false),
            Dto("V1", availability: "file_rate_limited_captcha_required"),
            Dto("V2", canDownload: false));
        Assert.Equal(new[] { "P1", "P2" }, list.Items.Select(i => i.Id));
        Assert.Equal(new[] { true, false }, list.Items.Select(i => i.Available));
        Assert.Equal(1, list.AvailableCount);
        Assert.Equal(100, list.TotalBytes);
        Assert.Null(list.ThumbnailUrl);
    }

    [Fact]
    public void Lists_without_a_usable_file()
    {
        Fails(ErrorCode.NoMediaInList, () => PixeldrainMapper.List(ListSample("pixeldrain-list-no-media.json"), "NoMed1a0"));
        Fails(ErrorCode.RateLimited, () => PixeldrainMapper.List(ListSample("pixeldrain-list-limited.json"), "Lim1tL1s"));
        Fails(ErrorCode.RateLimited, () => List(Dto("P1", "a.zip", canDownload: false), Dto("P2", "b.zip", canDownload: false)));
        Fails(ErrorCode.PrivateOrRemoved, () => PixeldrainMapper.List(new PixeldrainListDto { Success = false }, "x"));
    }

    [Fact]
    public void List_with_one_supported_file_is_a_single_item()
    {
        var content = PixeldrainMapper.List(ListSample("pixeldrain-list-single.json"), "OneL1st0");
        Assert.Equal("Vid0BBBB", Assert.IsType<LinkContent.Single>(content).Info.Id);
    }

    [Fact]
    public void Blank_list_title_and_invalid_list_id_fall_back()
    {
        var dto = new PixeldrainListDto { Id = "a/b", Title = "  ", Files = new List<PixeldrainFileDto> { Dto("A1"), Dto("B2") } };
        var list = Assert.IsType<LinkContent.FileList>(PixeldrainMapper.List(dto, ListId)).List;
        Assert.Equal(ListId, list.Id);
        Assert.Equal(ListId, list.Title);
    }

    [Theory]
    [InlineData(200, "{\"success\":false,\"value\":\"not_found\"}", 200, "not_found", null)]
    [InlineData(404, "{\"success\":false,\"value\":\"not_found\",\"message\":\"Gone\"}", 404, "not_found", "Gone")]
    [InlineData(429, "{\"success\":false,\"value\":\"file_rate_limited_captcha_required\"}", 429, "file_rate_limited_captcha_required", null)]
    [InlineData(403, "<html><body>Forbidden</body></html>", 403, null, null)]
    [InlineData(302, "", 302, null, null)]
    [InlineData(500, "[1]", 500, null, null)]
    public void Failure_responses(int code, string body, int expectedCode, string? value, string? message)
    {
        var response = PixeldrainResponse<PixeldrainListDto>.Parse(code, body);
        Assert.Null(response.Body);
        Assert.Equal(expectedCode, response.Failure!.HttpCode);
        Assert.Equal(value, response.Failure.Value);
        Assert.Equal(message, response.Failure.Message);
    }

    [Fact]
    public void Success_responses()
    {
        const string body = "{\"success\":true,\"id\":\"L1\",\"title\":\"2024-07-20T10:00:00Z\",\"extra\":1," +
            "\"files\":[{\"id\":\"a\",\"name\":\"a.mp4\",\"size\":null,\"availability\":null}]}";
        var response = PixeldrainResponse<PixeldrainListDto>.Parse(200, body);
        Assert.Null(response.Failure);
        Assert.Equal("2024-07-20T10:00:00Z", response.Body!.Title);
        var file = Assert.Single(response.Body.Files);
        Assert.Equal(0, file.Size);
        Assert.True(file.CanDownload);
        Assert.Equal("", file.Availability);

        Assert.ThrowsAny<JsonException>(() => PixeldrainResponse<PixeldrainFileDto>.Parse(200, "<html>captcha</html>"));
        Assert.ThrowsAny<JsonException>(() => PixeldrainResponse<PixeldrainFileDto>.Parse(200, ""));
    }

    [Fact]
    public void Failed_metadata_request()
    {
        var error = PixeldrainMapper.Failure(new PixeldrainFailure(429, "v", "m"), "file=x");
        Assert.Equal(ErrorCode.RateLimited, error.Code);
        Assert.Equal("pixeldrain file=x http=429 value=v message=m", error.Detail);
        var locked = new PixeldrainFailure(403, "file_rate_limited_captcha_required", null);
        Assert.Equal(ErrorCode.RateLimited, PixeldrainMapper.Failure(locked, "file=x").Code);
        Assert.True(PixeldrainErrors.IsBusy(new PixeldrainFailure(403, "max_concurrent_downloads", null)));
        Assert.False(PixeldrainErrors.IsBusy(locked));
    }

    [Fact]
    public void Exceptions()
    {
        ErrorCode Code(Exception e) => PixeldrainMapper.Exception(e, "file=x").Code;
        Assert.Equal(ErrorCode.Timeout, Code(new TaskCanceledException()));
        Assert.Equal(ErrorCode.Timeout, Code(new TimeoutException()));
        Assert.Equal(ErrorCode.Network, Code(new HttpRequestException("reset")));
        Assert.Equal(ErrorCode.Network, Code(new IOException("reset")));
        Assert.Equal(ErrorCode.Unknown, Code(new JsonReaderException("bad")));
        Assert.Equal(ErrorCode.Unknown, Code(new InvalidOperationException()));
        var known = new AppException(ErrorCode.NoSpace);
        Assert.Same(known, PixeldrainMapper.Exception(known, "file=x"));
    }
}
