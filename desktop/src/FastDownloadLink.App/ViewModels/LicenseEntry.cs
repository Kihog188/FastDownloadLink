using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;

namespace FastDownloadLink.App.ViewModels;

/// <summary>License of the app or of a component it uses.</summary>
public sealed class LicenseEntry
{
    private readonly string[] _files;

    private LicenseEntry(string name, string licenseName, params string[] files)
    {
        Name = name;
        LicenseName = licenseName;
        _files = files;
    }

    public static IReadOnlyList<LicenseEntry> All { get; } = new[]
    {
        new LicenseEntry("FastDownloadLink", "GPL-3.0-or-later", "gpl-3.0"),
        // The program itself is in the public domain; the packaged version contains components under the GPL.
        new LicenseEntry("yt-dlp", "Unlicense, GPL-3.0-or-later", "unlicense", "gpl-3.0"),
        new LicenseEntry("FFmpeg", "GPL-3.0-or-later", "gpl-3.0"),
        new LicenseEntry("QuickJS-NG", "MIT", "quickjs-ng"),
        new LicenseEntry("7-Zip", "LGPL-2.1-or-later", "7-zip", "lgpl-2.1"),
        new LicenseEntry("Newtonsoft.Json", "MIT", "newtonsoft-json"),
    };

    public string Name { get; }

    public string LicenseName { get; }

    /// <summary>The complete text; read each time, because it is rarely needed.</summary>
    public string Text => string.Join("\n\n\n", _files.Select(Read));

    private static string Read(string file)
    {
        var name = "FastDownloadLink.Licenses." + file + ".txt";
        using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(name) ?? throw new InvalidOperationException("Missing " + name);
        using var reader = new StreamReader(stream);
        return reader.ReadToEnd();
    }
}
