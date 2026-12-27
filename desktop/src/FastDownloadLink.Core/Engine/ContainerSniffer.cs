using System;
using System.IO;
using System.Text;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// Guesses a file extension from the first bytes of a downloaded file. Used when yt-dlp could not name the container
/// (<c>media.unknown_video</c>), which happens for plain file URLs served as application/octet-stream.
/// </summary>
public static class ContainerSniffer
{
    private const int HeaderBytes = 4096;
    private const int TransportStreamPacket = 188;
    private const byte TransportStreamSync = 0x47;

    /// <summary>One character per byte.</summary>
    private static readonly Encoding Latin1 = Encoding.GetEncoding(28591);

    /// <summary>Reads at most the first 4 KB of the stream.</summary>
    public static string? Sniff(Stream stream)
    {
        var header = new byte[HeaderBytes];
        var total = 0;
        while (total < header.Length)
        {
            var read = stream.Read(header, total, header.Length - total);
            if (read <= 0) break;
            total += read;
        }

        Array.Resize(ref header, total);
        return Sniff(header);
    }

    /// <returns>An extension without dot, "html" for a text page, or null when unknown.</returns>
    public static string? Sniff(byte[] header)
    {
        if (header.Length < 4) return null;
        var text = Latin1.GetString(header);
        if (header.Length >= 12 && At(text, 4, "ftyp"))
        {
            return text.Substring(8, 4) switch
            {
                "M4A " or "M4B " => "m4a",
                "qt  " => "mov",
                "3gp4" or "3gp5" or "3gp6" or "3g2a" => "3gp",
                _ => "mp4",
            };
        }

        if (At(text, 0, "\u001A\u0045\u00DF\u00A3")) return text.IndexOf("webm", StringComparison.Ordinal) >= 0 ? "webm" : "mkv";
        if (At(text, 0, "OggS")) return "ogg";
        if (At(text, 0, "fLaC")) return "flac";
        if (header.Length >= 12 && At(text, 0, "RIFF")) return At(text, 8, "WAVE") ? "wav" : At(text, 8, "AVI ") ? "avi" : null;
        if (At(text, 0, "FLV")) return "flv";
        if (At(text, 0, "ID3")) return "mp3";
        if (header.Length > TransportStreamPacket &&
            header[0] == TransportStreamSync &&
            header[TransportStreamPacket] == TransportStreamSync)
        {
            return "ts";
        }

        if (header[0] == 0xFF && (header[1] & 0xF6) == 0xF0) return "aac"; // ADTS: layer bits 00
        if (header[0] == 0xFF && (header[1] & 0xE0) == 0xE0) return "mp3"; // MPEG audio frame sync
        return LooksLikeText(text) ? "html" : null;
    }

    /// <summary>An error or captcha page saved instead of the file.</summary>
    private static bool LooksLikeText(string text)
    {
        var start = text.Substring(0, Math.Min(text.Length, 64)).TrimStart(' ', '\t', '\r', '\n');
        return start.Length > 0 && (start[0] == '<' || start[0] == '{');
    }

    private static bool At(string text, int offset, string value) =>
        string.CompareOrdinal(text, offset, value, 0, value.Length) == 0;
}
