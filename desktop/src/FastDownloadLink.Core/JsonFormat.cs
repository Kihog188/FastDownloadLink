using System.Globalization;
using Newtonsoft.Json;

namespace FastDownloadLink.Core;

/// <summary>How JSON written by other programs is read: null keeps the default, dates stay text.</summary>
internal static class JsonFormat
{
    public static readonly JsonSerializerSettings Settings = new()
    {
        Culture = CultureInfo.InvariantCulture,
        DateParseHandling = DateParseHandling.None,
        NullValueHandling = NullValueHandling.Ignore,
        MissingMemberHandling = MissingMemberHandling.Ignore,
        TypeNameHandling = TypeNameHandling.None,
    };
}
