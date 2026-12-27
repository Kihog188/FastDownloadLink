using FastDownloadLink.Core.Model;

namespace FastDownloadLink.Core.Links;

/// <summary>Where the metadata of a parsed link comes from.</summary>
public enum LinkTargetKind
{
    /// <summary>The value is a URL for yt-dlp.</summary>
    Engine,

    /// <summary>The value is a Pixeldrain file id.</summary>
    PixeldrainFile,

    /// <summary>The value is a Pixeldrain list id.</summary>
    PixeldrainList,
}

public sealed class LinkTarget
{
    public LinkTarget(LinkTargetKind kind, string value)
    {
        Kind = kind;
        Value = value;
    }

    public LinkTargetKind Kind { get; }

    public string Value { get; }
}

public abstract class LinkParseResult
{
    private LinkParseResult()
    {
    }

    public sealed class Valid : LinkParseResult
    {
        public Valid(string sourceUrl, string normalizedUrl, Platform platform, LinkTarget target)
        {
            SourceUrl = sourceUrl;
            NormalizedUrl = normalizedUrl;
            Platform = platform;
            Target = target;
        }

        /// <summary>First URL found in the text, with the scheme added if it was missing.</summary>
        public string SourceUrl { get; }

        /// <summary>
        /// <see cref="SourceUrl"/> without tracking parameters and fragment. For Pixeldrain the canonical
        /// <c>/u/&lt;id&gt;</c> or <c>/l/&lt;id&gt;</c> page.
        /// </summary>
        public string NormalizedUrl { get; }

        /// <summary>Text label only; <see cref="Platform.Other"/> still goes to yt-dlp.</summary>
        public Platform Platform { get; }

        public LinkTarget Target { get; }
    }

    /// <summary>Received text without any URL.</summary>
    public sealed class NoUrlFound : LinkParseResult
    {
    }

    /// <summary>Typed text that is not a URL.</summary>
    public sealed class Invalid : LinkParseResult
    {
    }

    /// <summary>Pure playlist link.</summary>
    public sealed class PlaylistNotSupported : LinkParseResult
    {
        public PlaylistNotSupported(string sourceUrl) => SourceUrl = sourceUrl;

        public string SourceUrl { get; }
    }

    /// <summary>Recognised host, unsupported page. Never sent to yt-dlp.</summary>
    public sealed class Unsupported : LinkParseResult
    {
        public Unsupported(string sourceUrl, Platform platform)
        {
            SourceUrl = sourceUrl;
            Platform = platform;
        }

        public string SourceUrl { get; }

        public Platform Platform { get; }
    }
}
