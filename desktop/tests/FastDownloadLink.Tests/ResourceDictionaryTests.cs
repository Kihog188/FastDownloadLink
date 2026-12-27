using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Xml.Linq;
using Xunit;

namespace FastDownloadLink.Tests;

/// <summary>A key missing from one dictionary fails silently at run time: the text or colour is just not there.</summary>
public class ResourceDictionaryTests
{
    private static readonly XNamespace Xaml = "http://schemas.microsoft.com/winfx/2006/xaml";

    [Theory]
    [InlineData("Strings.vi.xaml", "Strings.en.xaml")]
    [InlineData("Theme.Light.xaml", "Theme.Dark.xaml")]
    public void Both_files_have_the_same_keys(string first, string second)
    {
        var firstKeys = Read(first).Select(e => e.Key).ToList();
        var secondKeys = Read(second).Select(e => e.Key).ToList();

        Assert.NotEmpty(firstKeys);
        Assert.Equal(firstKeys.Distinct(), firstKeys);
        Assert.Equal(secondKeys.Distinct(), secondKeys);
        Assert.Equal(Array.Empty<string>(), firstKeys.Except(secondKeys));
        Assert.Equal(Array.Empty<string>(), secondKeys.Except(firstKeys));
    }

    [Fact]
    public void Both_languages_have_a_text_with_the_same_arguments_for_every_key()
    {
        var english = Read("Strings.en.xaml").ToDictionary(e => e.Key, e => e.Value);
        foreach (var entry in Read("Strings.vi.xaml"))
        {
            Assert.False(string.IsNullOrWhiteSpace(entry.Value), entry.Key);
            Assert.False(string.IsNullOrWhiteSpace(english[entry.Key]), entry.Key);
            Assert.True(Arguments(entry.Value).SetEquals(Arguments(english[entry.Key])), entry.Key);
        }
    }

    private static HashSet<string> Arguments(string text) =>
        new(Regex.Matches(text, @"\{\d+\}").Cast<Match>().Select(m => m.Value), StringComparer.Ordinal);

    private static List<KeyValuePair<string, string>> Read(string file) =>
        XDocument.Load(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "app", file)).Root!.Elements()
            .Select(e => new KeyValuePair<string, string>((string)e.Attribute(Xaml + "Key")!, e.Value))
            .ToList();
}
