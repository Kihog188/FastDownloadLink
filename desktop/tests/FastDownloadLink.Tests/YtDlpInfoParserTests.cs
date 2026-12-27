using System;
using System.Linq;
using FastDownloadLink.Core.Engine;
using FastDownloadLink.Core.Model;
using Xunit;

namespace FastDownloadLink.Tests;

public class YtDlpInfoParserTests
{
    private const string Url = "https://example.com/x";

    private static MediaInfo Sample(string file) => YtDlpInfoParser.Parse(SharedCases.Sample(file), Url);

    private static MediaFormat Format(MediaInfo info, string id) => info.Formats.Single(f => f.FormatId == id);

    private static void Fails(ErrorCode code, string output) =>
        Assert.Equal(code, Assert.Throws<AppException>(() => YtDlpInfoParser.Parse(output, Url)).Code);

    [Theory, Cultures]
    public void Video_with_many_formats(string culture) => TestCultures.Run(culture, () =>
    {
        var info = Sample("info_youtube.json");
        Assert.Equal("k3Xb9Qm2LwE", info.Id);
        Assert.Equal("Youtube", info.ExtractorKey);
        Assert.Equal(Platform.YouTube, info.Platform);
        Assert.Equal("Sample video", info.Title);
        Assert.Equal("Sample Channel", info.Uploader);
        Assert.Equal("https://i.ytimg.com/vi/k3Xb9Qm2LwE/maxresdefault.jpg", info.ThumbnailUrl);
        Assert.Equal(768, info.DurationSeconds);
        Assert.Equal("https://www.youtube.com/watch?v=k3Xb9Qm2LwE", info.WebpageUrl);
        Assert.False(info.DirectFile);
        Assert.Null(info.FileSizeBytes);
        Assert.DoesNotContain(info.Formats, f => f.FormatId == "sb0");

        var audio = Format(info, "140");
        Assert.Null(audio.VideoCodec);
        Assert.Null(audio.Height);
        Assert.Equal("mp4a.40.2", audio.AudioCodec);
        Assert.Equal(12_400_000, audio.FileSizeBytes);
        Assert.Equal(129.5, audio.BitrateKbps);

        Assert.Equal(1080, Format(info, "137").Height);
        Assert.Null(Format(info, "137").AudioCodec);
        Assert.Equal(2160, Format(info, "401").Height);
        // Only an approximate size, printed as a float.
        Assert.Equal(48_000_000, Format(info, "18").FileSizeBytes);
        Assert.Equal(500.1, Format(info, "18").BitrateKbps);
    });

    [Fact]
    public void Vertical_video_uses_the_short_side_and_missing_codecs_count_as_muxed()
    {
        var info = Sample("info_tiktok_vertical.json");
        Assert.Equal(Platform.TikTok, info.Platform);
        Assert.Equal("7301234567890123456", info.Title); // The title is empty.
        Assert.Equal(1080, Format(info, "bytevc1_1080p_1").Height);
        var small = Format(info, "h264_540p_1");
        Assert.Equal(576, small.Height);
        Assert.True(small.HasVideo && small.HasAudio);
    }

    [Fact]
    public void Top_level_format_is_used_when_formats_is_missing()
    {
        var info = Sample("info_single_format.json");
        Assert.Equal(Platform.X, info.Platform);
        var only = Assert.Single(info.Formats);
        Assert.Equal("http-2176", only.FormatId);
        Assert.Equal(720, only.Height);
        Assert.True(only.HasVideo && only.HasAudio);
    }

    [Fact]
    public void Playlists_live_streams_and_unusable_output_are_errors()
    {
        Fails(ErrorCode.PlaylistNotSupported, SharedCases.Sample("info_playlist.json"));
        Fails(ErrorCode.PlaylistNotSupported, "{\"_type\":\"multi_video\",\"id\":\"a\"}");
        Fails(ErrorCode.LiveNotSupported, SharedCases.Sample("info_live.json"));
        Fails(ErrorCode.LiveNotSupported, "{\"id\":\"a\",\"live_status\":\"is_upcoming\"}");
        Fails(ErrorCode.Unknown, "{\"title\":\"no id\"}");
        foreach (var output in new[] { "not json", "", "null", "[]", "{\"id\":\"a\"", "{\"id\":\"a\"} trailing" })
        {
            Fails(ErrorCode.Unknown, output);
        }
    }

    [Fact]
    public void Stray_lines_before_the_document_are_skipped()
    {
        var info = YtDlpInfoParser.Parse("some noise\r\n{\"id\":\"a\",\"extractor_key\":\"Facebook\"}\n", Url);
        Assert.Equal(Platform.Facebook, info.Platform);
        Assert.Equal(Url, info.WebpageUrl);

        var pretty = "[debug] something\n{\n  \"id\": \"abc\",\n  \"formats\": [\n    {\n      \"format_id\": \"18\",\n      \"ext\": \"mp4\"\n    }\n  ]\n}\n";
        info = YtDlpInfoParser.Parse(pretty, Url);
        Assert.Equal("abc", info.Id);
        Assert.Equal("18", Assert.Single(info.Formats).FormatId);
    }

    [Fact]
    public void Text_that_looks_like_a_date_stays_text()
    {
        const string date = "2024-07-20T10:00:00.000Z";
        Assert.Equal(date, YtDlpInfoParser.Parse("{\"id\":\"a\",\"title\":\"" + date + "\"}", Url).Title);
    }

    [Fact]
    public void Direct_files()
    {
        var video = Sample("generic-direct-mp4.json");
        Assert.True(video.DirectFile);
        Assert.Equal(Platform.Other, video.Platform);
        Assert.Null(video.FileSizeBytes);
        var format = Assert.Single(video.Formats);
        Assert.Equal("mp4", format.Ext);
        Assert.Null(format.Height);
        Assert.True(format.HasVideo && format.HasAudio); // audio_ext "none" is ignored for a plain video file.

        var audio = Sample("generic-direct-mp3.json");
        Assert.True(audio.DirectFile);
        Assert.Equal(8_600_000, audio.FileSizeBytes);
        format = Assert.Single(audio.Formats);
        Assert.True(!format.HasVideo && format.HasAudio);

        var mixed = Sample("generic-mixed.json");
        Assert.False(mixed.DirectFile);
        Assert.Equal(720, Format(mixed, "hls-720").Height);
        Assert.True(Format(mixed, "direct").HasVideo);
        Assert.Null(Format(mixed, "direct").Height);
    }

    [Theory]
    [InlineData("YoutubeTab", Platform.YouTube)]
    [InlineData("VMTiktok", Platform.TikTok)]
    [InlineData("TIKTOK", Platform.TikTok)]
    [InlineData("Twitter", Platform.X)]
    [InlineData("InstagramIOS", Platform.Instagram)]
    [InlineData("FacebookReel", Platform.Facebook)]
    [InlineData("Vimeo", Platform.Other)]
    [InlineData(null, Platform.Other)]
    public void Extractor_keys(string? key, Platform expected)
    {
        foreach (var culture in TestCultures.All)
        {
            TestCultures.Run(culture, () => Assert.Equal(expected, YtDlpInfoParser.PlatformForExtractor(key)));
        }
    }

    /// <summary>Expected is "video codec/audio codec" with "-" for no stream, or null when the format is dropped.</summary>
    [Theory]
    [InlineData("'vcodec':'none','acodec':'opus','ext':'webm'", "-/opus")]
    [InlineData("'vcodec':'none','ext':'m4a'", "-/unknown")]
    [InlineData("'vcodec':'none','acodec':'none','ext':'jpg'", null)]
    [InlineData("'vcodec':'avc1','acodec':'mp4a'", "avc1/mp4a")]
    [InlineData("'vcodec':'avc1','acodec':'none'", "avc1/-")]
    [InlineData("'vcodec':'avc1'", "avc1/-")]
    [InlineData("'width':640,'height':360,'ext':'mp4'", "unknown/unknown")]
    [InlineData("'acodec':'none','height':360", "unknown/-")]
    [InlineData("'ext':'mp4','video_ext':'mp4','audio_ext':'none'", "unknown/unknown")]
    [InlineData("'ext':'unknown_video','video_ext':'webm'", "unknown/unknown")]
    [InlineData("'ext':'MKV'", "unknown/unknown")]
    [InlineData("'ext':'ts'", "unknown/unknown")]
    [InlineData("'ext':'mp3','video_ext':'none','audio_ext':'mp3'", "-/unknown")]
    [InlineData("'ext':'flac'", "-/unknown")]
    [InlineData("'acodec':'aac','ext':'aac'", "-/aac")]
    [InlineData("'ext':'bin'", null)]
    [InlineData("'ext':'pdf','video_ext':'none','audio_ext':'none'", null)]
    [InlineData("'vcodec':'none','acodec':'none','ext':'mhtml','width':160,'height':90", null)]
    [InlineData("'ext':'mp4','video_ext':'mp4','format_note':'storyboard'", null)]
    public void Stream_classification(string fields, string? expected)
    {
        var json = ("{'id':'a','formats':[{'format_id':'f'," + fields + "}]}").Replace('\'', '"');
        var format = YtDlpInfoParser.Parse(json, Url).Formats.SingleOrDefault();
        Assert.Equal(expected, format == null ? null : (format.VideoCodec ?? "-") + "/" + (format.AudioCodec ?? "-"));
    }

    [Fact]
    public void Numbers_are_rounded_or_dropped()
    {
        MediaInfo Info(string fields) => YtDlpInfoParser.Parse("{\"id\":\"a\",\"ext\":\"mp4\"," + fields + "}", Url);
        Assert.Equal(13, Info("\"duration\":12.5").DurationSeconds);
        Assert.Null(Info("\"duration\":0").DurationSeconds);
        Assert.Null(Info("\"duration\":null").DurationSeconds);
        Assert.Null(Assert.Single(Info("\"filesize\":0").Formats).FileSizeBytes);
        Assert.Equal(long.MaxValue, Assert.Single(Info("\"filesize\":1e30").Formats).FileSizeBytes);
    }
}
