using System;
using Newtonsoft.Json;

namespace FastDownloadLink.Core.Pixeldrain;

/// <summary>An answer that is not 2xx, or 2xx with <c>{"success":false}</c>.</summary>
public sealed class PixeldrainFailure
{
    public PixeldrainFailure(int httpCode, string? value, string? message)
    {
        HttpCode = httpCode;
        Value = value;
        Message = message;
    }

    public int HttpCode { get; }

    /// <summary>
    /// Pixeldrain's machine code ("not_found", "file_rate_limited_captcha_required"…); null when the body is not
    /// Pixeldrain JSON.
    /// </summary>
    public string? Value { get; }

    public string? Message { get; }
}

/// <summary>Either a body or a failure.</summary>
internal sealed class PixeldrainResponse<T>
    where T : class
{
    private PixeldrainResponse(T? body, PixeldrainFailure? failure)
    {
        Body = body;
        Failure = failure;
    }

    public T? Body { get; }

    public PixeldrainFailure? Failure { get; }

    /// <summary>Interprets a finished HTTP exchange.</summary>
    /// <exception cref="JsonException">Malformed 2xx body.</exception>
    public static PixeldrainResponse<T> Parse(int httpCode, string body)
    {
        var error = ReadError(body);
        if (httpCode < 200 || httpCode > 299 || error?.Success == false)
        {
            return new(null, new PixeldrainFailure(httpCode, NullIfBlank(error?.Value), NullIfBlank(error?.Message)));
        }

        var result = JsonConvert.DeserializeObject<T>(body, JsonFormat.Settings);
        return new(result ?? throw new JsonSerializationException("empty body"), null);
    }

    private static PixeldrainErrorDto? ReadError(string body)
    {
        try
        {
            return JsonConvert.DeserializeObject<PixeldrainErrorDto>(body, JsonFormat.Settings);
        }
        catch (JsonException)
        {
            return null;
        }
    }

    private static string? NullIfBlank(string? value) => string.IsNullOrWhiteSpace(value) ? null : value;
}
