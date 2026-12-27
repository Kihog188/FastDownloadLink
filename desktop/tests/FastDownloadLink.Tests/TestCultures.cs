using System;
using System.Collections.Generic;
using System.Globalization;
using System.Reflection;
using System.Threading;
using Xunit;
using Xunit.Sdk;

namespace FastDownloadLink.Tests;

internal static class TestCultures
{
    /// <summary>
    /// vi-VN writes 1.5 as "1,5"; tr-TR also changes the case of the letter I. Machine data must not be affected.
    /// </summary>
    public static readonly string[] All = { "en-US", "vi-VN", "tr-TR" };

    public static void Run(string culture, Action test)
    {
        var thread = Thread.CurrentThread;
        var (previous, previousUi) = (thread.CurrentCulture, thread.CurrentUICulture);
        try
        {
            thread.CurrentCulture = thread.CurrentUICulture = new CultureInfo(culture, useUserOverride: false);
            test();
        }
        finally
        {
            (thread.CurrentCulture, thread.CurrentUICulture) = (previous, previousUi);
        }
    }
}

/// <summary>Runs a theory with one string argument, the culture name, once per culture.</summary>
internal sealed class CulturesAttribute : DataAttribute
{
    public override IEnumerable<object[]> GetData(MethodInfo testMethod)
    {
        foreach (var culture in TestCultures.All) yield return new object[] { culture };
    }
}

public class TestCulturesTests
{
    [Fact]
    public void The_cultures_really_differ()
    {
        TestCultures.Run("en-US", () => Assert.Equal("1.5", 1.5.ToString(CultureInfo.CurrentCulture)));
        TestCultures.Run("vi-VN", () => Assert.Equal("1,5", 1.5.ToString(CultureInfo.CurrentCulture)));
        TestCultures.Run("tr-TR", () => Assert.Equal("ı", "I".ToLower(CultureInfo.CurrentCulture)));
    }
}
