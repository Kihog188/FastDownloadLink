using System;
using System.IO;
using System.Text;
using System.Threading;
using FastDownloadLink.Core.Model;
using Newtonsoft.Json;
using Newtonsoft.Json.Converters;

namespace FastDownloadLink.Core.Storage;

/// <summary>
/// One JSON document with the version before it as <c>.bak</c>. A power loss at any moment leaves at least one of them
/// complete. Files with damaged content are renamed, never overwritten. A file that cannot be opened is a different
/// case: it is most likely fine and only held by another program, so nothing is done to it.
/// </summary>
internal sealed class AtomicJsonFile<T>
    where T : class
{
    public const string BackupSuffix = ".bak";

    internal static readonly JsonSerializerSettings Settings = CreateSettings();

    private static readonly TimeSpan RetryDelay = TimeSpan.FromMilliseconds(50);

    private readonly string _path;
    private readonly Action<TimeSpan> _sleep;

    /// <param name="sleep">Pause between two attempts to open a file.</param>
    public AtomicJsonFile(string path, Action<TimeSpan>? sleep = null)
    {
        _path = path;
        _sleep = sleep ?? Thread.Sleep;
    }

    private enum Content
    {
        Missing,
        Good,
        Damaged,
        Locked,
    }

    /// <summary>Reads the document, or the backup when the document is missing or damaged.</summary>
    /// <param name="wait">How long to try while another program holds a file.</param>
    /// <param name="document">Null when there is nothing usable.</param>
    /// <param name="isIntact">False when the document itself was damaged or is gone, so newer changes may be lost.</param>
    /// <param name="isValid">Further condition for a document that could be read.</param>
    /// <returns>
    /// False when a file is there but could not be opened. Its content is unknown: the caller must not save.
    /// </returns>
    public bool TryLoad(TimeSpan wait, out T? document, out bool isIntact, Func<T, bool>? isValid = null)
    {
        document = null;
        isIntact = true;
        var attempts = 1 + (int)(wait.TotalMilliseconds / RetryDelay.TotalMilliseconds);
        foreach (var path in new[] { _path, _path + BackupSuffix })
        {
            Content content;
            while ((content = ReadOrSetAside(path, isValid, out document)) == Content.Locked)
            {
                if (--attempts <= 0) return false;
                _sleep(RetryDelay);
            }

            if (content == Content.Damaged) isIntact = false;
            if (content != Content.Good) continue;
            // The backup is always older than what was saved last.
            if (path != _path) isIntact = false;
            return true;
        }

        return true;
    }

    /// <exception cref="IOException"/>
    /// <exception cref="UnauthorizedAccessException"/>
    public void Save(T document)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
        var text = JsonConvert.SerializeObject(document, Formatting.Indented, Settings);
        if (!File.Exists(_path))
        {
            AtomicFile.WriteAllText(_path, text);
            return;
        }

        var temp = _path + AtomicFile.TempSuffix;
        using (var stream = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            var bytes = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false).GetBytes(text);
            stream.Write(bytes, 0, bytes.Length);
            stream.Flush(flushToDisk: true);
        }

        for (var attempt = 1; ; attempt++)
        {
            try
            {
                File.Replace(temp, _path, _path + BackupSuffix, ignoreMetadataErrors: true);
                return;
            }
            catch (IOException) when (attempt < 5)
            {
                // Held for a moment by a backup program or an antivirus.
                Thread.Sleep(50);
                if (!File.Exists(_path) && File.Exists(temp))
                {
                    File.Move(temp, _path);
                    return;
                }
            }
        }
    }

    private static Content ReadOrSetAside(string path, Func<T, bool>? isValid, out T? document)
    {
        document = null;
        try
        {
            var text = File.ReadAllText(path);
            document = Parse(text);
            if (document != null && isValid?.Invoke(document) != false) return Content.Good;
            document = null;
            var target = path + ".unreadable";
            File.Delete(target);
            File.Move(path, target);
            return Content.Damaged;
        }
        catch (Exception e) when (e is FileNotFoundException or DirectoryNotFoundException)
        {
            return Content.Missing;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return Content.Locked;
        }
    }

    private static T? Parse(string text)
    {
        try
        {
            return JsonConvert.DeserializeObject<T>(text, Settings);
        }
        catch (Exception e) when (e is JsonException or ArgumentException or FormatException or OverflowException)
        {
            return null;
        }
    }

    private static JsonSerializerSettings CreateSettings()
    {
        var settings = new JsonSerializerSettings
        {
            Culture = JsonFormat.Settings.Culture,
            DateParseHandling = DateParseHandling.None,
            NullValueHandling = NullValueHandling.Ignore,
            MissingMemberHandling = MissingMemberHandling.Ignore,
            TypeNameHandling = TypeNameHandling.None,
        };
        settings.Converters.Add(new StringEnumConverter());
        settings.Converters.Add(new FormatChoiceConverter());
        return settings;
    }
}

/// <summary>"video:720", "audio:m4a", "audio:mp3" or "original".</summary>
internal sealed class FormatChoiceConverter : JsonConverter
{
    public override bool CanConvert(Type objectType) => typeof(FormatChoice).IsAssignableFrom(objectType);

    public override void WriteJson(JsonWriter writer, object? value, JsonSerializer serializer) => writer.WriteValue(value switch
    {
        FormatChoice.Video video => FormattableString.Invariant($"video:{video.Height}"),
        FormatChoice.Audio { Container: AudioContainer.M4a } => "audio:m4a",
        FormatChoice.Audio => "audio:mp3",
        FormatChoice.OriginalFile => "original",
        _ => null,
    });

    public override object? ReadJson(JsonReader reader, Type objectType, object? existingValue, JsonSerializer serializer)
    {
        var text = reader.Value as string;
        switch (text)
        {
            case null when reader.TokenType == JsonToken.Null:
                return null;
            case "original":
                return FormatChoice.Original;
            case "audio:m4a":
                return new FormatChoice.Audio(AudioContainer.M4a);
            case "audio:mp3":
                return new FormatChoice.Audio(AudioContainer.Mp3);
        }

        const string video = "video:";
        if (text?.StartsWith(video, StringComparison.Ordinal) == true
            && int.TryParse(text.Substring(video.Length), System.Globalization.NumberStyles.None, serializer.Culture, out var height))
        {
            return new FormatChoice.Video(height);
        }

        throw new JsonSerializationException("Unknown format choice");
    }
}
