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
using System.Text.RegularExpressions;
using Kthoms.Operaton.RestClient.Api;

namespace Kthoms.Operaton.RestClient.Tests;

public sealed record Part(string Name, string? FileName, byte[] Content, string? ContentType = null)
{
    public string Text => Encoding.UTF8.GetString(Content);
}

public static class Helpers
{
    public static byte[] ReadAllBytes(this Stream stream)
    {
        using var copy = new MemoryStream();
        stream.CopyTo(copy);
        return copy.ToArray();
    }

    public static OperatonClient Client(StubServer stub, Action<OperatonClientOptions>? configure = null)
    {
        var options = new OperatonClientOptions { BaseUrl = stub.BaseUrl, Timeout = TimeSpan.FromSeconds(10) };
        configure?.Invoke(options);
        return new OperatonClient(options);
    }

    /// <summary>The parts of a multipart/form-data body, byte for byte.</summary>
    public static IReadOnlyList<Part> Parts(Recorded request)
    {
        var contentType = request.Header("Content-Type") ?? throw new InvalidOperationException("no content type");
        var boundary = Regex.Match(contentType, "boundary=\"?([^\";]+)\"?").Groups[1].Value;
        Assert.NotEmpty(boundary);
        var latin1 = Encoding.Latin1; // one char per byte, so that offsets are byte offsets
        var text = latin1.GetString(request.Body);
        var parts = new List<Part>();
        foreach (var raw in text.Split("--" + boundary))
        {
            if (raw.Trim() is "" or "--")
            {
                continue;
            }

            var headerEnd = raw.IndexOf("\r\n\r\n", StringComparison.Ordinal);
            var headers = raw[..headerEnd];
            var content = raw[(headerEnd + 4)..];
            content = content.EndsWith("\r\n", StringComparison.Ordinal) ? content[..^2] : content;
            var name = Regex.Match(headers, "name=\"?([^\";\\r\\n]+)\"?").Groups[1].Value;
            var file = Regex.Match(headers, "filename\\*?=(?:utf-8'')?\"?([^\";\\r\\n]+)\"?", RegexOptions.IgnoreCase);
            parts.Add(new Part(name, file.Success ? FileName(file.Groups[1].Value) : null, latin1.GetBytes(content), Regex.Match(headers, "^Content-Type:[ \\t]*(.+?)\\s*$", RegexOptions.IgnoreCase | RegexOptions.Multiline).Groups[1].Value is { Length: > 0 } partType ? partType : null));
        }

        return parts;
    }

    /// <summary>Parses JSON without turning date-like strings into dates.</summary>
    public static Newtonsoft.Json.Linq.JObject Json(string text)
    {
        using var reader = new Newtonsoft.Json.JsonTextReader(new StringReader(text)) { DateParseHandling = Newtonsoft.Json.DateParseHandling.None };
        return Newtonsoft.Json.Linq.JObject.Load(reader);
    }

    /// <summary>HttpClient writes a non-ASCII file name as RFC 2047 (=?utf-8?B?...?=); the engine reads it back (see the integration tests).</summary>
    private static string FileName(string value)
    {
        var encoded = Regex.Match(value, @"^=\?utf-8\?B\?(.+)\?=$", RegexOptions.IgnoreCase);
        return encoded.Success ? Encoding.UTF8.GetString(Convert.FromBase64String(encoded.Groups[1].Value)) : Uri.UnescapeDataString(value);
    }

    public static Exception Unwrap(Exception e) => e is AggregateException { InnerException: { } inner } ? inner : e;

    /// <summary>The message and the messages of every inner exception, with their types and the text of the exception itself.</summary>
    public static string Everything(Exception e) => e.ToString() + string.Join("|", Chain(e).Select(x => x.Message));

    private static IEnumerable<Exception> Chain(Exception? e)
    {
        for (; e is not null; e = e.InnerException)
        {
            yield return e;
        }
    }

    /// <summary>An API over a configuration of its own, as <see cref="OperatonClient"/> builds one (the generated constructors are removed).</summary>
    public static VersionApi VersionApi(Kthoms.Operaton.RestClient.Client.Configuration configuration, HttpClient? http = null)
    {
        var api = new Kthoms.Operaton.RestClient.Client.ApiClient(
            http ?? new HttpClient(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false }) { Timeout = Timeout.InfiniteTimeSpan });
        return new VersionApi(api, api, configuration);
    }

    public static IVersionApi Version(OperatonClient client) => client.Api<IVersionApi>();
}
