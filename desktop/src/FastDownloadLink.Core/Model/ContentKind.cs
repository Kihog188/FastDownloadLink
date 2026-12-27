namespace FastDownloadLink.Core.Model;

public enum ContentKind
{
    /// <summary>Video or audio.</summary>
    Media,

    /// <summary>A compressed file or one part of a multi-part set: saved byte for byte under its own name.</summary>
    Archive,
}
