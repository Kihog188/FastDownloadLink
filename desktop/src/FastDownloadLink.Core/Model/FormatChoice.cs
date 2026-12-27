using System;

namespace FastDownloadLink.Core.Model;

public enum AudioContainer
{
    M4a,
    Mp3,
}

/// <summary>Container of a video downloaded by resolution. Has no effect on Original and audio choices.</summary>
public enum VideoContainer
{
    Mp4,
    Mkv,
}

/// <summary>What the user chose in the format list. Compared by value.</summary>
public abstract class FormatChoice : IEquatable<FormatChoice>
{
    public const int MaxVideoHeight = 1080;
    public const int Mp3BitrateKbps = 192;

    /// <summary>The single source file as delivered: no merge, no re-encode, no height cap.</summary>
    public static readonly FormatChoice Original = new OriginalFile();

    private FormatChoice()
    {
    }

    public bool Equals(FormatChoice? other) => (this, other) switch
    {
        (Video a, Video b) => a.Height == b.Height,
        (Audio a, Audio b) => a.Container == b.Container,
        (OriginalFile, OriginalFile) => true,
        _ => false,
    };

    public override bool Equals(object? obj) => Equals(obj as FormatChoice);

    public override int GetHashCode() => this switch
    {
        Video video => video.Height,
        Audio audio => -1 - (int)audio.Container,
        _ => 0,
    };

    public static bool operator ==(FormatChoice? left, FormatChoice? right) =>
        left is null ? right is null : left.Equals(right);

    public static bool operator !=(FormatChoice? left, FormatChoice? right) => !(left == right);

    public sealed class Video : FormatChoice
    {
        public Video(int height) => Height = height;

        public int Height { get; }
    }

    public sealed class Audio : FormatChoice
    {
        public Audio(AudioContainer container) => Container = container;

        public AudioContainer Container { get; }
    }

    public sealed class OriginalFile : FormatChoice
    {
        internal OriginalFile()
        {
        }
    }
}
