using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Text.RegularExpressions;
using FastDownloadLink.Core.Model;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;
using Xunit;
using Xunit.Sdk;

namespace FastDownloadLink.Tests;

/// <summary>
/// Language-neutral cases in <c>testdata/*.json</c>: an array of name, input and expected. Enum values are written in
/// UPPER_SNAKE_CASE, a format choice as "video:720", "audio:M4A" or "original".
/// </summary>
internal static class SharedCases
{
    private static readonly ConcurrentDictionary<string, JArray> Loaded = new(StringComparer.Ordinal);

    public static JArray Load(string file) =>
        Loaded.GetOrAdd(file, name => (JArray)Parse(Path.Combine("testdata", name + ".json")));

    private static JToken Parse(string relativePath)
    {
        using var reader = new JsonTextReader(new StringReader(ReadText(relativePath))) { DateParseHandling = DateParseHandling.None };
        return JToken.ReadFrom(reader);
    }

    public static string Sample(string file) => ReadText(Path.Combine("samples", file));

    /// <summary>Runs one case under a culture and compares the neutral form of the result with the expected one.</summary>
    public static void Run(string file, string culture, string name, Func<JToken, JToken?> actual)
    {
        var testCase = Load(file).Single(c => (string?)c["name"] == name);
        TestCultures.Run(culture, () =>
        {
            var expected = testCase["expected"]!;
            var result = actual(testCase["input"]!);
            if (result is null or JValue { Value: null }) result = JValue.CreateNull();
            Assert.True(JToken.DeepEquals(expected, result), "Expected: " + Show(expected) + "\nActual:   " + Show(result));
        });
    }

    public static string Neutral(Enum value) => value is Platform
        ? value.ToString().ToUpperInvariant()
        : Regex.Replace(value.ToString(), "(?<=[a-z])(?=[A-Z])", "_", RegexOptions.CultureInvariant).ToUpperInvariant();

    public static T ToEnum<T>(JToken? token)
        where T : struct, Enum =>
        Enum.GetValues(typeof(T)).Cast<T>().Single(value => Neutral(value) == (string?)token);

    public static string Neutral(FormatChoice choice) => choice switch
    {
        FormatChoice.Video video => FormattableString.Invariant($"video:{video.Height}"),
        FormatChoice.Audio audio => "audio:" + Neutral(audio.Container),
        _ => "original",
    };

    public static FormatChoice? ToChoice(JToken? token)
    {
        var parts = ((string?)token)?.Split(':');
        return parts?[0] switch
        {
            null => null,
            "video" => new FormatChoice.Video(JsonConvert.DeserializeObject<int>(parts[1])),
            "audio" => new FormatChoice.Audio(ToEnum<AudioContainer>(parts[1])),
            "original" => FormatChoice.Original,
            _ => throw new ArgumentException("unknown choice " + token),
        };
    }

    private static string ReadText(string relativePath) =>
        File.ReadAllText(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, relativePath), Encoding.UTF8);

    private static string Show(JToken token) => token.ToString(Formatting.None);
}

/// <summary>Runs a theory with the arguments (culture, case name) for every case of a file under every culture.</summary>
internal sealed class SharedCasesAttribute : DataAttribute
{
    private readonly string file;

    public SharedCasesAttribute(string file) => this.file = file;

    public override IEnumerable<object[]> GetData(MethodInfo testMethod)
    {
        var names = SharedCases.Load(file).Select(c => (string)c["name"]!).ToList();
        if (names.Count == 0 || names.Distinct().Count() != names.Count)
        {
            throw new InvalidOperationException(file + " has no cases or repeats a name");
        }

        return TestCultures.All.SelectMany(culture => names.Select(name => new object[] { culture, name }));
    }
}
