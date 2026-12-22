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
public static class OperatonJson
{
    /// <summary>Creates the settings the client reads and writes JSON with.</summary>
    public static JsonSerializerSettings CreateSettings() => new()
    {
        // OpenAPI generated types generally hide default constructors.
        ConstructorHandling = ConstructorHandling.AllowNonPublicDefaultConstructor,
        ContractResolver = new DefaultContractResolver
        {
            NamingStrategy = new CamelCaseNamingStrategy { OverrideSpecifiedNames = false },
        },

        // a string that looks like a date is a string (a String variable); the date converter reads the dates of the models
        DateParseHandling = DateParseHandling.None,
        FloatParseHandling = FloatParseHandling.Double,
        MissingMemberHandling = MissingMemberHandling.Ignore,

        // the engine reads an absent property as null, as it reads an explicit null
        NullValueHandling = NullValueHandling.Ignore,
        Converters = { new OperatonDateConverter(), new OperatonFloatConverter() },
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
    internal static async Task BufferAsync(HttpResponseMessage response, Uri? requested, CancellationToken cancellationToken)
    {
        using var memory = new MemoryStream();
        Exception? readError = null;
        try
        {
            using var stream = await response.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false);
            await stream.CopyToAsync(memory, cancellationToken).ConfigureAwait(false);
        }
        catch (Exception e) when (e is IOException or HttpRequestException)
        {
            // cancellation and timeouts are not caught here: they are the caller's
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

        var finalUri = response.RequestMessage?.RequestUri;
        if (requested is not null && finalUri is not null && finalUri.AbsoluteUri != requested.AbsoluteUri)
        {
            throw await OperatonApiException.RedirectFollowedAsync(response, requested).ConfigureAwait(false);
        }
    }

    /// <summary>True for an answer of <c>text/html</c> or <c>application/xhtml+xml</c>.</summary>
    internal static bool IsWebPage(HttpResponseMessage response) =>
        response.Content.Headers.ContentType?.MediaType is { } type
        && (type.Equals("text/html", StringComparison.OrdinalIgnoreCase) || type.Equals("application/xhtml+xml", StringComparison.OrdinalIgnoreCase));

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
        catch (ArgumentException)
        {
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
public sealed class OperatonDateConverter : JsonConverter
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

/// <summary>Reads an enum as its string; an unknown value reads as null (as 0, without a name, for a required enum) instead of failing the answer.</summary>
public sealed class OperatonEnumConverter : StringEnumConverter
{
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
            return Nullable.GetUnderlyingType(objectType) is not null ? null : Activator.CreateInstance(objectType);
        }
    }
}

/// <summary>Refuses NaN and Infinity in a body: JSON has no such numbers, and the default would send a string or null.</summary>
public sealed class OperatonFloatConverter : JsonConverter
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
