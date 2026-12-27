using System;
using System.Globalization;

namespace FastDownloadLink.App.Text;

/// <summary>Numbers, sizes and dates as shown to the user.</summary>
public static class Formatters
{
    private const double UnitStep = 1000;

    private static readonly string[] SizeUnits = { "B", "kB", "MB", "GB", "TB" };

    /// <summary>"m:ss" under one hour, "h:mm:ss" from one hour.</summary>
    public static string Duration(long totalSeconds)
    {
        var seconds = Math.Max(0, totalSeconds);
        return seconds >= 3600
            ? FormattableString.Invariant($"{seconds / 3600}:{seconds % 3600 / 60:00}:{seconds % 60:00}")
            : FormattableString.Invariant($"{seconds / 60}:{seconds % 60:00}");
    }

    /// <summary>
    /// "78,4 MB" or "78.4 MB". One decimal below 100 units, none from 100 up; a decimal of zero is dropped.
    /// </summary>
    public static string Bytes(long bytes, CultureInfo culture)
    {
        if (Math.Abs(bytes) < UnitStep) return bytes.ToString(CultureInfo.InvariantCulture) + " B";
        double value = bytes;
        var unit = 0;
        // 999.5 would be rounded to 1000 and belongs to the next unit.
        while (Math.Abs(value) >= 999.5 && unit < SizeUnits.Length - 1)
        {
            value /= UnitStep;
            unit++;
        }

        var rounded = Math.Round(value, Math.Abs(value) < 100 ? 1 : 0, MidpointRounding.AwayFromZero);
        return rounded.ToString("0.#", culture) + " " + SizeUnits[unit];
    }

    public static string Speed(long bytesPerSecond, CultureInfo culture) => Bytes(bytesPerSecond, culture) + "/s";

    /// <summary>Whole percent, rounded down so an unfinished download never shows 100 %.</summary>
    public static int Percent(double fraction) => (int)Math.Floor(Math.Min(1, Math.Max(0, fraction)) * 100 + 1e-9);

    /// <summary>"20 thg 12" or "Dec 20", with the year when it is not the current one.</summary>
    public static string Date(DateTime date, DateTime today, CultureInfo culture)
    {
        var vietnamese = culture.TwoLetterISOLanguageName == "vi";
        var sameYear = date.Year == today.Year;
        if (vietnamese)
        {
            var text = date.Day.ToString(CultureInfo.InvariantCulture) + " thg " + date.Month.ToString(CultureInfo.InvariantCulture);
            return sameYear ? text : text + ", " + date.Year.ToString(CultureInfo.InvariantCulture);
        }

        return date.ToString(sameYear ? "MMM d" : "MMM d, yyyy", culture);
    }
}
