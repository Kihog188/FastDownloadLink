using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;

namespace FastDownloadLink.Core.Engine;

/// <summary>
/// Turns an argument list into the single string that Windows passes to a program, following the parsing rules of
/// <c>CommandLineToArgvW</c>. .NET Framework has no <c>ProcessStartInfo.ArgumentList</c>. No shell is involved, so
/// characters such as <c>&amp;</c>, <c>|</c>, <c>%</c> and <c>^</c> have no special meaning and are left alone.
/// </summary>
public static class CommandLine
{
    private static readonly char[] NeedsQuotes = { ' ', '\t', '\n', '\v', '\r', '"' };

    public static string Join(IEnumerable<string> arguments) => string.Join(" ", arguments.Select(Quote));

    public static string Quote(string argument)
    {
        // The native string ends at the first NUL, which would silently drop every later argument.
        if (argument.IndexOf('\0') >= 0) throw new ArgumentException("An argument cannot contain a NUL character.", nameof(argument));
        if (argument.Length > 0 && argument.IndexOfAny(NeedsQuotes) < 0) return argument;

        var result = new StringBuilder(argument.Length + 2).Append('"');
        var backslashes = 0;
        foreach (var c in argument)
        {
            if (c == '\\')
            {
                backslashes++;
                continue;
            }

            // Backslashes are only special in front of a quote: there each one is doubled and the quote is escaped.
            result.Append('\\', c == '"' ? backslashes * 2 + 1 : backslashes).Append(c);
            backslashes = 0;
        }

        // The closing quote must not be escaped by backslashes at the end of the argument.
        return result.Append('\\', backslashes * 2).Append('"').ToString();
    }
}
