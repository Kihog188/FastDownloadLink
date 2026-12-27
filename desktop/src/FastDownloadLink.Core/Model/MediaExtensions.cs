using System;
using System.Collections.Generic;

namespace FastDownloadLink.Core.Model;

/// <summary>File extensions used to classify direct files. Lookups ignore case.</summary>
public static class MediaExtensions
{
    private static readonly HashSet<string> Video = Set("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi", "flv", "ts");
    private static readonly HashSet<string> Audio = Set("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus");

    /// <summary>Accepted from a file host and opened like the others, but nothing is known about their content.</summary>
    private static readonly HashSet<string> OtherMedia = Set(
        "3g2", "asf", "divx", "f4v", "m2ts", "m2v", "mpe", "mpeg", "mpg", "mts", "ogm", "ogv", "qt", "rm", "rmvb", "vob", "wmv",
        "ac3", "aif", "aiff", "alac", "amr", "ape", "m4b", "mka", "mp2", "oga", "weba", "wma", "wv");

    /// <summary>What Windows or a common program runs, installs or mounts when it is opened.</summary>
    private static readonly HashSet<string> Programs = Set(
        "ade", "adp", "apk", "appinstaller", "application", "appx", "appxbundle", "bat", "chm", "cmd", "com", "cpl", "diagcab",
        "dll", "drv", "exe", "gadget", "hlp", "hta", "img", "inf", "ins", "iso", "isp", "jar", "jnlp", "js", "jse", "lnk", "mjs",
        "msc", "msi", "msix", "msixbundle", "msp", "mst", "ocx", "pif", "ps1", "psd1", "psm1", "py", "pyw", "reg", "scf", "scr",
        "sct", "settingcontent", "sh", "shb", "shs", "sys", "url", "vb", "vbe", "vbs", "vhd", "vhdx", "website", "ws", "wsc",
        "wsf", "wsh", "xll");

    private static readonly HashSet<string> NonMedia = Set("html", "htm", "json", "txt", "php");

    public static bool IsVideo(string ext) => Video.Contains(ext);

    public static bool IsAudio(string ext) => Audio.Contains(ext);

    /// <summary>Every extension that belongs to a video or audio player. None of them is a program or a script.</summary>
    public static bool IsMedia(string ext) => IsVideo(ext) || IsAudio(ext) || OtherMedia.Contains(ext);

    public static bool IsProgram(string ext) => Programs.Contains(ext);

    /// <summary>Responses that mean "not the file" (captcha or error page).</summary>
    public static bool IsNonMedia(string ext) => NonMedia.Contains(ext);

    private static HashSet<string> Set(params string[] values) => new(values, StringComparer.OrdinalIgnoreCase);
}
