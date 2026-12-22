// Copyright 2026 the Operaton Extensions contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

using System.Text;
using Kthoms.Operaton.RestClient.Client;
using Newtonsoft.Json;
using Newtonsoft.Json.Converters;
using Newtonsoft.Json.Serialization;

namespace Kthoms.Operaton.RestClient;

/// <summary>The JSON settings of the client: the engine's date form, date-like strings stay strings, no nulls on the wire.</summary>
internal static class OperatonJson
{
    // one resolver for all settings: it caches the contracts of the 200 models, a new one per call would build them again
    private static readonly DefaultContractResolver Resolver = new()
    {
        NamingStrategy = new CamelCaseNamingStrategy { OverrideSpecifiedNames = false },
    };

    /// <summary>Creates the settings the client reads and writes JSON with.</summary>
    internal static JsonSerializerSettings CreateSettings() => new()
    {
        // OpenAPI generated types generally hide default constructors.
        ConstructorHandling = ConstructorHandling.AllowNonPublicDefaultConstructor,
        ContractResolver = Resolver,

        // text after the JSON (a web page behind a result: "[]<html>") makes the answer unreadable, it is not a result
        CheckAdditionalContent = true,

        // a string that looks like a date is a string (a String variable); the date converter reads the dates of the models
        DateParseHandling = DateParseHandling.None,
        FloatParseHandling = FloatParseHandling.Double,
        MissingMemberHandling = MissingMemberHandling.Ignore,

        // the engine reads an absent property as null, as it reads an explicit null
        NullValueHandling = NullValueHandling.Ignore,
        Converters = { new OperatonDateConverter(), new OperatonFloatConverter(), new OperatonSystemTextJsonConverter() },
    };

    private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<object, Exception> ReadErrors = new();

    /// <summary>The error that cut the body of this answer (or of the <see cref="IApiResponse"/> made from it) short, if any.</summary>
    internal static Exception? ReadErrorOf(object answer) => ReadErrors.TryGetValue(answer, out var error) ? error : null;

    /// <summary>Remembers, for the answer made from <paramref name="response"/>, the error that cut its body short.</summary>
    internal static void CarryReadError(HttpResponseMessage response, object answer)
    {
        if (ReadErrors.TryGetValue(response, out var error))
        {
            ReadErrors.AddOrUpdate(answer, error);
        }
    }

    /// <summary>
    /// Reads the whole body under the deadline and the cancellation of the call, and keeps what arrived: a body that is cut short (the
    /// connection ends before the Content-Length) leaves the status, the part that was read and the read error, not a bare
    /// exception. Then refuses an answer that came from another URL than the request: a redirect followed by an
    /// <see cref="HttpClient"/> of the caller's own (it cannot be inspected for that) would turn a write into another one.
    /// </summary>
    internal static async Task BufferAsync(HttpResponseMessage response, HttpMethod requestedMethod, Uri? requested, CancellationToken cancellationToken)
    {
        using var memory = new MemoryStream();
        Exception? readError = null;
        try
        {
            using var stream = await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false);
            await stream.CopyToAsync(memory, cancellationToken).ConfigureAwait(false);
        }
        // InvalidOperationException: what the Brotli decoder throws for data it cannot decode (gzip and deflate throw InvalidDataException)
        catch (Exception e) when (e is IOException or HttpRequestException or InvalidDataException or InvalidOperationException)
        {
            // cancellation and timeouts are the caller's: a read that failed because the call was cancelled ends the call with the cancellation,
            // not with a read error (the language's cancel signal is kept)
            cancellationToken.ThrowIfCancellationRequested();
            readError = e;
        }

        var buffered = new ByteArrayContent(memory.ToArray());
        foreach (var header in response.Content.Headers)
        {
            if (!header.Key.Equals("Content-Length", StringComparison.OrdinalIgnoreCase))
            {
                buffered.Headers.TryAddWithoutValidation(header.Key, header.Value);
            }
        }

        response.Content.Dispose();
        response.Content = buffered;
        if (readError is not null)
        {
            ReadErrors.AddOrUpdate(response, readError);
        }

        // a redirect of an HttpClient of the caller's own: the URL differs, or the method (a POST that became a GET answers from its own URL)
        var final = response.RequestMessage;
        if (requested is not null && final?.RequestUri is { } finalUri
            && (finalUri.AbsoluteUri != requested.AbsoluteUri || final.Method != requestedMethod))
        {
            throw await OperatonApiException.RedirectFollowedAsync(response, requestedMethod, requested).ConfigureAwait(false);
        }
    }

    /// <summary>True for an answer of <c>text/html</c> or <c>application/xhtml+xml</c>.</summary>
    internal static bool IsWebPage(HttpResponseMessage response) =>
        response.Content.Headers.ContentType?.MediaType is { } type
        && (type.Equals("text/html", StringComparison.OrdinalIgnoreCase) || type.Equals("application/xhtml+xml", StringComparison.OrdinalIgnoreCase));

    /// <summary>
    /// Reads the 2xx answer of an operation by the type of its result. A body that was cut short is an error for every type (a model,
    /// a list, a file, a text and an operation without a result alike), the answer of an operation without a result is not a web page,
    /// bytes and files are what arrived (an empty 200 body is an empty file with its type, a 204 is no result: null), the rest see <see cref="ReadAsync"/>.
    /// </summary>
    internal static async Task<object> ReadAnswerAsync(HttpResponseMessage response, Type type, JsonSerializerSettings settings)
    {
        if (ReadErrorOf(response) is { } readError)
        {
            throw await OperatonApiException.UnreadableAsync(response, type, readError).ConfigureAwait(false);
        }

        if (type == typeof(object) && IsWebPage(response))
        {
            throw await OperatonApiException.UnreadableAsync(response, type, new InvalidOperationException("the answer is a web page (text/html) where the engine answers none, a login page or a proxy")).ConfigureAwait(false);
        }

        if (response.StatusCode == System.Net.HttpStatusCode.NoContent && (type == typeof(byte[]) || type == typeof(FileParameter)))
        {
            // "no content" is "no result" (a process definition without a diagram: the declared type is nullable), not a file of zero bytes
            return null!;
        }

        if (type == typeof(byte[]))
        {
            return await response.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
        }

        if (type == typeof(FileParameter))
        {
            var bytes = await response.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
            var answeredType = response.Content.Headers.ContentType is { } header ? System.Net.Http.Headers.MediaTypeHeaderValue.Parse(header.ToString()) : null;
            return FileParameter.OfAnswer(bytes, FileNameOf(response), answeredType);
        }

        return await ReadAsync(response, type, settings).ConfigureAwait(false);
    }

    /// <summary>
    /// The name the engine gave a download (<c>filename*</c> first, then <c>filename</c>; a space, an umlaut and quotes are kept), or an
    /// empty string. A header that is absent, malformed or without a usable name never costs the answer, only the name.
    /// </summary>
    internal static string FileNameOf(HttpResponseMessage response)
    {
        string?[] candidates;
        try
        {
            var disposition = response.Content.Headers.ContentDisposition;
            candidates = [disposition?.FileNameStar, disposition?.FileName];
        }
        catch (Exception e) when (e is FormatException or ArgumentException)
        {
            // a header that cannot be read has no name; the answer is the body, which is complete
            return string.Empty;
        }

        foreach (var candidate in candidates)
        {
            var name = ClientUtils.SanitizeFilename((candidate ?? string.Empty).Trim().Trim('"', '\''));
            if (!string.IsNullOrWhiteSpace(name) && !name.Any(char.IsControl) && !name.Contains('"', StringComparison.Ordinal))
            {
                return name;
            }
        }

        return string.Empty;
    }

    /// <summary>
    /// Reads the answer of an operation: strictly decoded text (the charset of the answer, UTF-8 without one; an unknown charset or an
    /// invalid byte is an error), then, for a text result the text, otherwise JSON of the type. An empty or <c>null</c> body for an
    /// operation with a result, and valid JSON that does not fit the type, are errors as well as broken JSON: an
    /// <see cref="OperatonApiException"/> with the status, the URL, the body and the parser's error as the cause.
    /// </summary>
    internal static async Task<object> ReadAsync(HttpResponseMessage response, Type type, JsonSerializerSettings settings)
    {
        try
        {
            if (response.StatusCode == System.Net.HttpStatusCode.NoContent)
            {
                // "no content" is the engine's answer where the result is optional (complete a task without withVariablesInReturn); the
                // result is null, which says "nothing was returned", where an empty body with 200 is an error
                return null!;
            }

            var bytes = await response.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
            var text = StrictText(bytes, response.Content.Headers.ContentType?.CharSet);
            if (type == typeof(string))
            {
                return text;
            }

            var value = JsonConvert.DeserializeObject(text, type, settings);
            if (value is null && type != typeof(object))
            {
                throw new JsonSerializationException(text.Length == 0 ? "the answer is empty, the operation has a result" : "the answer is null, the operation has a result");
            }

            if (value is System.Collections.IList list && type.IsGenericType && type.GetGenericArguments()[0] is { IsClass: true, Namespace: "Kthoms.Operaton.RestClient.Model" }
                && list.Cast<object?>().Any(item => item is null))
            {
                throw new JsonSerializationException("the answer has null where a model is due in a list");
            }

            return value!;
        }
        catch (Exception e) when (e is not OperatonApiException)
        {
            throw await OperatonApiException.UnreadableAsync(response, type, e).ConfigureAwait(false);
        }
    }

    /// <summary>The text of an answer for a message or <c>RawContent</c>: the charset of the answer, else UTF-8, with replacement characters; never an error.</summary>
    internal static async Task<string> ReadLenientAsync(HttpResponseMessage response)
    {
        var bytes = await response.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
        Encoding encoding;
        try
        {
            encoding = Encoding.GetEncoding(response.Content.Headers.ContentType?.CharSet?.Trim('"') ?? "utf-8");
        }
        catch (Exception e) when (e is ArgumentException or NotSupportedException)
        {
            // an unknown or unsupported charset (hex, utf-7, ...): the text is shown as UTF-8, the status is what matters
            encoding = Encoding.UTF8;
        }

        return StripBom(encoding.GetString(bytes));
    }

    private static string StrictText(byte[] bytes, string? charset)
    {
        var name = charset?.Trim('"');
        var encoding = string.IsNullOrEmpty(name)
            ? new UTF8Encoding(false, true)
            : Encoding.GetEncoding(name, EncoderFallback.ExceptionFallback, DecoderFallback.ExceptionFallback);
        return StripBom(encoding.GetString(bytes));
    }

    private static string StripBom(string text) => text.Length > 0 && text[0] == '\uFEFF' ? text[1..] : text;
}

/// <summary>Writes every date-time in the engine's form, in a model and in an untyped value; reads the forms of <see cref="OperatonDates.Parse"/>.</summary>
internal sealed class OperatonDateConverter : JsonConverter
{
    /// <inheritdoc />
    public override bool CanConvert(Type objectType)
    {
        var type = Nullable.GetUnderlyingType(objectType) ?? objectType;
        return type == typeof(DateTimeOffset) || type == typeof(DateTime) || type == typeof(DateOnly) || type == typeof(TimeOnly);
    }

    /// <inheritdoc />
    public override void WriteJson(JsonWriter writer, object? value, JsonSerializer serializer)
    {
        switch (value)
        {
            case null:
                writer.WriteNull();
                break;
            case DateTimeOffset offset:
                writer.WriteValue(OperatonDates.Format(offset));
                break;
            case DateTime dateTime:
                writer.WriteValue(OperatonDates.Format(dateTime));
                break;
            default:
                throw new JsonSerializationException(
                    value.GetType().Name + " is not a date-time: the engine reads one form only. Format it yourself, or use DateTimeOffset.");
        }
    }

    /// <inheritdoc />
    public override object? ReadJson(JsonReader reader, Type objectType, object? existingValue, JsonSerializer serializer)
    {
        var type = Nullable.GetUnderlyingType(objectType) ?? objectType;
        if (reader.TokenType == JsonToken.Null)
        {
            if (type != objectType || !objectType.IsValueType)
            {
                return null;
            }

            throw new JsonSerializationException("null is not a " + type.Name);
        }

        if (reader.TokenType != JsonToken.String || reader.Value is not string text)
        {
            throw new JsonSerializationException("a date-time is a string, not " + reader.TokenType);
        }

        var parsed = OperatonDates.Parse(text);
        if (type == typeof(DateTimeOffset))
        {
            return parsed;
        }

        if (type == typeof(DateTime))
        {
            return parsed.UtcDateTime;
        }

        throw new JsonSerializationException(type.Name + " is not a date-time: the engine reads one form only");
    }
}

/// <summary>
/// Reads an enum as its string; an unknown value reads as null instead of failing the answer, so it is recognizable as unknown (no
/// property of an answer is a required enum). Where null cannot be (a required enum of a request model) an unknown value is an error:
/// it never becomes the first member or a number without a name.
/// </summary>
internal sealed class OperatonEnumConverter : StringEnumConverter
{
    /// <inheritdoc />
    public override void WriteJson(JsonWriter writer, object? value, JsonSerializer serializer)
    {
        // a required enum that was left out is the default value of its type: a number without a name, which the engine would read as no
        // type at all (or as another one); it is refused here, before anything is sent
        if (value is not null && !Enum.IsDefined(value.GetType(), value))
        {
            throw new JsonSerializationException("the enum property of type " + value.GetType().Name + " has no value (it was left out or is not one of the values of the API): set it");
        }

        base.WriteJson(writer, value, serializer);
    }

    /// <inheritdoc />
    public override object? ReadJson(JsonReader reader, Type objectType, object? existingValue, JsonSerializer serializer)
    {
        var isString = reader.TokenType == JsonToken.String;
        try
        {
            return base.ReadJson(reader, objectType, existingValue, serializer);
        }
        catch (JsonSerializationException) when (isString)
        {
            // the reader still stands on the string: the value is unknown to this client, the rest of the answer is not
            if (Nullable.GetUnderlyingType(objectType) is null)
            {
                throw;
            }

            return null;
        }
    }
}

/// <summary>Refuses NaN and Infinity in a body: JSON has no such numbers, and the default would send a string or null.</summary>
internal sealed class OperatonFloatConverter : JsonConverter
{
    /// <inheritdoc />
    public override bool CanRead => false;

    /// <inheritdoc />
    public override bool CanConvert(Type objectType)
    {
        var type = Nullable.GetUnderlyingType(objectType) ?? objectType;
        return type == typeof(double) || type == typeof(float);
    }

    /// <inheritdoc />
    public override void WriteJson(JsonWriter writer, object? value, JsonSerializer serializer)
    {
        switch (value)
        {
            case null:
                writer.WriteNull();
                break;
            case double d when double.IsFinite(d):
                writer.WriteValue(d);
                break;
            case float f when float.IsFinite(f):
                writer.WriteValue(f);
                break;
            default:
                throw new JsonSerializationException("NaN and Infinity cannot be sent: JSON has no such number");
        }
    }

    /// <inheritdoc />
    public override object ReadJson(JsonReader reader, Type objectType, object? existingValue, JsonSerializer serializer) =>
        throw new NotSupportedException("not implemented: this converter only writes");
}

/// <summary>
/// Writes a <c>System.Text.Json</c> value (a <see cref="System.Text.Json.JsonElement"/>, <see cref="System.Text.Json.JsonDocument"/>
/// or node, such as the value of a variable read with System.Text.Json) as its JSON, not as the properties of the struct.
/// </summary>
internal sealed class OperatonSystemTextJsonConverter : JsonConverter
{
    /// <inheritdoc />
    public override bool CanRead => false;

    /// <inheritdoc />
    public override bool CanConvert(Type objectType) =>
        objectType == typeof(System.Text.Json.JsonElement) || objectType == typeof(System.Text.Json.JsonDocument)
        || typeof(System.Text.Json.Nodes.JsonNode).IsAssignableFrom(objectType);

    /// <inheritdoc />
    public override void WriteJson(JsonWriter writer, object? value, JsonSerializer serializer)
    {
        switch (value)
        {
            case null:
                writer.WriteNull();
                break;
            case System.Text.Json.JsonElement { ValueKind: System.Text.Json.JsonValueKind.Undefined }:
                throw new JsonSerializationException("an undefined JsonElement (default(JsonElement)) has no JSON to send");
            case System.Text.Json.JsonElement element:
                writer.WriteRawValue(element.GetRawText());
                break;
            case System.Text.Json.JsonDocument document:
                writer.WriteRawValue(document.RootElement.GetRawText());
                break;
            case System.Text.Json.Nodes.JsonNode node:
                writer.WriteRawValue(node.ToJsonString());
                break;
            default:
                throw new JsonSerializationException(value.GetType().Name + " is not a System.Text.Json value");
        }
    }

    /// <inheritdoc />
    public override object ReadJson(JsonReader reader, Type objectType, object? existingValue, JsonSerializer serializer) =>
        throw new NotSupportedException("not implemented: this converter only writes");
}
