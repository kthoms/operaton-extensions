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

using Kthoms.Operaton.RestClient.Client;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;

namespace Kthoms.Operaton.RestClient;

/// <summary>
/// An answer outside 2xx (also a 3xx: redirects are not followed) or an answer that cannot be read. Carries the status, the
/// complete body and, when the body is the engine's error, its type and message. The response headers are in <see cref="ApiException.Headers"/>.
/// </summary>
public sealed class OperatonApiException : ApiException
{
    private const int MessageBodyLimit = 500;

    private OperatonApiException(int status, string message, string body, Multimap<string, string>? headers, string? engineType, string? engineMessage, Exception? cause)
        : base(status, message, body, headers!, cause!)
    {
        Body = body;
        EngineType = engineType;
        EngineMessage = engineMessage;
    }

    /// <summary>The HTTP status.</summary>
    public int Status => ErrorCode;

    /// <summary>The complete body of the answer as text; empty when there was none.</summary>
    public string Body { get; }

    /// <summary>The <c>type</c> of the engine's error (<c>InvalidRequestException</c>), when the body is one.</summary>
    public string? EngineType { get; }

    /// <summary>The <c>message</c> of the engine's error, when the body is one.</summary>
    public string? EngineMessage { get; }

    /// <summary>The exception for an answer outside 2xx, or null for a 2xx.</summary>
    public static Exception? FromResponse(string? operation, IApiResponse response)
    {
        ArgumentNullException.ThrowIfNull(response);
        var status = (int)response.StatusCode;
        if (status is >= 200 and < 300)
        {
            return null;
        }

        var body = response.RawContent ?? string.Empty;
        var (type, engineMessage) = ReadEngineError(body);
        var message = "Error calling " + operation + ": " + status + " " + response.ErrorText + ": " + Shorten(engineMessage ?? body);
        var readError = OperatonJson.ReadErrorOf(response);
        if (readError is not null)
        {
            message += " (the body was cut short: " + readError.Message + ")";
        }

        return new OperatonApiException(status, message, body, response.Headers, type, engineMessage, readError);
    }

    internal static async Task<Exception> UnreadableAsync(HttpResponseMessage response, Type type, Exception cause)
    {
        var body = await OperatonJson.ReadLenientAsync(response).ConfigureAwait(false);
        var status = (int)response.StatusCode;
        if (OperatonJson.ReadErrorOf(response) is { } readError)
        {
            cause = readError;
        }

        var message = "Cannot read the answer (status " + status + ", " + response.RequestMessage?.Method + " " + Describe(response.RequestMessage?.RequestUri)
            + ") as " + type.Name + ": " + cause.Message + "; body: " + Shorten(body);
        var headers = new Multimap<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var header in response.Headers.Concat(response.Content.Headers))
        {
            headers.Add(header.Key, string.Join(", ", header.Value));
        }

        return new OperatonApiException(status, message, body, headers, null, null, cause);
    }

    /// <summary>
    /// An answer that came from another URL, or as another method, than the request: a redirect that an <see cref="HttpClient"/> of the
    /// caller's own followed, or a handler of that client that rewrote the URL of the request. The request was sent in both cases.
    /// </summary>
    internal static async Task<Exception> RedirectFollowedAsync(HttpResponseMessage response, HttpMethod requestedMethod, Uri requested)
    {
        var body = await OperatonJson.ReadLenientAsync(response).ConfigureAwait(false);
        var status = (int)response.StatusCode;

        // the target of a redirect is the Location header: only its host is named, a token in its path or query stays out of the message
        var answeredFrom = response.RequestMessage?.RequestUri;
        var message = "The call " + requestedMethod + " " + Describe(requested) + " was answered as " + response.RequestMessage?.Method + " from "
            + (answeredFrom is null ? "another URL" : answeredFrom.GetComponents(UriComponents.SchemeAndServer, UriFormat.UriEscaped))
            + " (status " + status + "): the request WAS SENT and may have been carried out. Either the HttpClient follows redirects (which turns a write into another request: set AllowAutoRedirect = false on its handler), "
            + "or a handler of the HttpClient changed the URL (or the method) of the request: let it restore request.RequestUri (and Method) before it returns the answer";
        var headers = new Multimap<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var header in response.Headers.Concat(response.Content.Headers))
        {
            headers.Add(header.Key, string.Join(", ", header.Value));
        }

        return new OperatonApiException(status, message, body, headers, null, null, OperatonJson.ReadErrorOf(response));
    }

    /// <summary>A URL for a message: scheme, host, port and path; never user info, query or fragment (a token or a filter value may be in them).</summary>
    internal static string Describe(Uri? uri) =>
        uri is null ? "(unknown URL)" : uri.GetComponents(UriComponents.SchemeAndServer | UriComponents.Path, UriFormat.UriEscaped);

    private static (string? Type, string? Message) ReadEngineError(string body)
    {
        if (string.IsNullOrWhiteSpace(body))
        {
            return (null, null);
        }

        JToken parsed;
        try
        {
            // a message that looks like a date ("2030-01-23T13:42:42.000+0200") stays the text the engine sent
            using var reader = new JsonTextReader(new StringReader(body)) { DateParseHandling = DateParseHandling.None, FloatParseHandling = FloatParseHandling.Decimal };
            parsed = JToken.Load(reader);
            if (reader.Read())
            {
                // text after the JSON: not an error of the engine
                return (null, null);
            }
        }
        catch (JsonReaderException)
        {
            // not JSON, such as the page of a proxy: the body is kept as it is, there is no engine error to read
            return (null, null);
        }

        return parsed is JObject obj
            ? (obj["type"]?.Type == JTokenType.String ? (string?)obj["type"] : null,
                obj["message"]?.Type == JTokenType.String ? (string?)obj["message"] : null)
            : (null, null);
    }

    private static string Shorten(string text) =>
        text.Length <= MessageBodyLimit ? text : text[..MessageBodyLimit] + "... (" + text.Length + " characters, see Body)";
}
