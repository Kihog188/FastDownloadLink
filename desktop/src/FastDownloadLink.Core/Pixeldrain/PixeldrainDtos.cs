using System.Collections.Generic;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Pixeldrain;

// Pixeldrain public API bodies. Every field is optional with a default; unknown keys are ignored.

internal sealed class PixeldrainFileDto
{
    [JsonProperty("id")] public string Id { get; set; } = "";

    [JsonProperty("name")] public string Name { get; set; } = "";

    [JsonProperty("size")] public long Size { get; set; }

    [JsonProperty("mime_type")] public string MimeType { get; set; } = "";

    /// <summary>Relative to the API root, for example "/file/&lt;id&gt;/thumbnail".</summary>
    [JsonProperty("thumbnail_href")] public string ThumbnailHref { get; set; } = "";

    [JsonProperty("can_download")] public bool CanDownload { get; set; } = true;

    /// <summary>Empty, or the reason the file cannot be downloaded.</summary>
    [JsonProperty("availability")] public string Availability { get; set; } = "";

    [JsonProperty("availability_message")] public string AvailabilityMessage { get; set; } = "";
}

internal sealed class PixeldrainListDto
{
    [JsonProperty("success")] public bool Success { get; set; } = true;

    [JsonProperty("id")] public string Id { get; set; } = "";

    [JsonProperty("title")] public string Title { get; set; } = "";

    [JsonProperty("files")] public List<PixeldrainFileDto> Files { get; set; } = new();
}

internal sealed class PixeldrainErrorDto
{
    [JsonProperty("success")] public bool? Success { get; set; }

    [JsonProperty("value")] public string? Value { get; set; }

    [JsonProperty("message")] public string? Message { get; set; }
}
