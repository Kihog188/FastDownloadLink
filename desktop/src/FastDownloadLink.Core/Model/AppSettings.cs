namespace FastDownloadLink.Core.Model;

public enum AppLanguage
{
    System,
    Vietnamese,
    English,
}

/// <summary>Size and position of the main window while it is not maximized, in device independent units.</summary>
public sealed class WindowPlacement
{
    public double Left { get; set; }

    public double Top { get; set; }

    public double Width { get; set; }

    public double Height { get; set; }

    public bool Maximized { get; set; }
}

public sealed class AppSettings
{
    public AppLanguage Language { get; set; } = AppLanguage.System;

    public VideoContainer VideoContainer { get; set; } = VideoContainer.Mp4;

    /// <summary>Null means the default folder.</summary>
    public string? DownloadFolder { get; set; }

    /// <summary>Last video or audio choice. Archives do not change it.</summary>
    public FormatChoice? LastChoice { get; set; }

    /// <summary>Null until the window was closed once.</summary>
    public WindowPlacement? Window { get; set; }

    public AppSettings Clone() => (AppSettings)MemberwiseClone();
}
