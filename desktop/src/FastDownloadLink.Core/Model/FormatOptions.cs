using System.Collections.Generic;

namespace FastDownloadLink.Core.Model;

public sealed class FormatOption
{
    public FormatOption(FormatChoice choice, long? estimatedBytes)
    {
        Choice = choice;
        EstimatedBytes = estimatedBytes;
    }

    public FormatChoice Choice { get; }

    public long? EstimatedBytes { get; }
}

public sealed class FormatOptions
{
    public FormatOptions(
        IReadOnlyList<FormatOption> video,
        IReadOnlyList<FormatOption> audio,
        FormatOption? file,
        FormatChoice preselected)
    {
        Video = video;
        Audio = audio;
        File = file;
        Preselected = preselected;
    }

    /// <summary>
    /// Distinct heights descending, none above <see cref="FormatChoice.MaxVideoHeight"/>; or a single Original; or empty.
    /// </summary>
    public IReadOnlyList<FormatOption> Video { get; }

    /// <summary>M4A then MP3, or a single Original.</summary>
    public IReadOnlyList<FormatOption> Audio { get; }

    /// <summary>The only row of an archive; the video and audio groups are then empty.</summary>
    public FormatOption? File { get; }

    public FormatChoice Preselected { get; }
}
