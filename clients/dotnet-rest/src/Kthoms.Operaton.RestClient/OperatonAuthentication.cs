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

namespace Kthoms.Operaton.RestClient;

/// <summary>Checks of credentials and header values. Messages never contain a value.</summary>
internal static class OperatonAuthentication
{
    internal static bool HasControlOrSpace(string value) => value.Any(c => char.IsControl(c) || c == ' ');

    /// <summary>A header name is a token (RFC 9110, 5.6.2): letters, digits and ! # $ % &amp; ' * + - . ^ _ ` | ~, nothing else.</summary>
    internal static bool IsToken(string name) =>
        name.Length > 0 && name.All(c => c < 128 && (char.IsAsciiLetterOrDigit(c) || "!#$%&'*+-.^_`|~".Contains(c, StringComparison.Ordinal)));

    internal static void RequireHeaderName(string name)
    {
        if (string.IsNullOrEmpty(name) || !IsToken(name))
        {
            throw new ArgumentException("a header name is empty or is not a token (letters, digits and !#$%&'*+-.^_`|~ only): '" + (name ?? "") + "'");
        }
    }

    /// <summary>The headers the client sets itself, which a configured header would duplicate or break.</summary>
    internal static void RequireNotManaged(string name)
    {
        if (name.StartsWith("Content-", StringComparison.OrdinalIgnoreCase)
            || name.Equals("Host", StringComparison.OrdinalIgnoreCase)
            || name.Equals("Accept", StringComparison.OrdinalIgnoreCase)
            || name.Equals("Transfer-Encoding", StringComparison.OrdinalIgnoreCase)
            || name.Equals("Authorization", StringComparison.OrdinalIgnoreCase))
        {
            throw new ArgumentException("the header '" + name + "' is set by the client (the body, the representation asked for, the connection or the credentials) and cannot be configured: use the Username, Password or BearerToken options, or your own HttpClient");
        }
    }

    /// <summary>True when the headers hold one of this name (names are not case sensitive).</summary>
    internal static bool HasHeader(IDictionary<string, string>? headers, string name) =>
        headers is not null && headers.Keys.Any(key => key.Equals(name, StringComparison.OrdinalIgnoreCase));

    internal static void RequireHeaderValue(string name, string? value)
    {
        if (value is null || value.Any(c => (char.IsControl(c) && c != '\t') || c > 126))
        {
            throw new ArgumentException("the value of the header '" + name + "' is null, has a control character such as a line break, or has a character outside ASCII (HTTP/1.1 headers are sent as ASCII and such a value would arrive altered or fail at the send); the value is not shown");
        }
    }

    /// <summary>
    /// Basic credentials: a user name that is not empty and a password that is not null (an empty password is valid basic authentication),
    /// or neither; a bearer token: not empty, no blank or control character; not both.
    /// </summary>
    internal static void Check(string? username, string? password, string? token)
    {
        var basicStarted = username is not null || password is not null;
        if (basicStarted)
        {
            CheckBasic(username, password);
        }

        CheckToken(token, basicStarted);
    }

    internal static void CheckBasic(string? username, string? password)
    {
        if (string.IsNullOrEmpty(username) || password is null)
        {
            throw new ArgumentException("incomplete basic credentials: a user name (not empty) and a password (null is none, an empty one is valid) are needed, a call without them would go out unauthenticated");
        }

        // sent as UTF-8, which the engine decodes since JDK 18; a lone surrogate cannot be encoded, and a ':' in the user name
        // would move part of it into the password
        try
        {
            _ = new UTF8Encoding(false, true).GetBytes(username + ":" + password);
        }
        catch (EncoderFallbackException)
        {
            throw new ArgumentException("the user name or the password is not valid Unicode text (a lone surrogate) and cannot be sent as UTF-8; the values are not shown");
        }

        if (username.Contains(':', StringComparison.Ordinal))
        {
            throw new ArgumentException("the user name has a ':', which basic authentication cannot carry; the value is not shown");
        }
    }

    internal static void CheckToken(string? token, bool basicStarted)
    {
        if (token is not null)
        {
            if (string.IsNullOrWhiteSpace(token))
            {
                throw new ArgumentException("the bearer token is empty, a call without it would go out unauthenticated");
            }

            if (token.Any(c => c <= ' ' || c >= 127))
            {
                throw new ArgumentException("the bearer token has a character that is not printable ASCII (a blank, a line break, a letter with an accent, ...); the token is not shown");
            }
        }

        if (basicStarted && token is not null)
        {
            throw new ArgumentException("basic authentication and a bearer token are both set: choose one");
        }
    }

    /// <summary>The credentials of the configuration as one pair: one read of a <see cref="Configuration"/>, checked.</summary>
    internal static BasicCredentials? Credentials(IReadableConfiguration configuration)
    {
        if (configuration is Configuration own)
        {
            return own.Basic;
        }

        var username = configuration.Username;
        var password = configuration.Password;
        return username is null && password is null ? null : BasicCredentials.Create(username, password);
    }

    /// <summary>The value of the Authorization header for basic authentication, or null when none is set.</summary>
    internal static string? BasicHeader(IReadableConfiguration configuration) =>
        Credentials(configuration) is { } basic ? "Basic " + Convert.ToBase64String(new UTF8Encoding(false).GetBytes(basic.Username + ":" + basic.Password)) : null;

    internal static void Apply(HttpRequestMessage request, IReadableConfiguration configuration)
    {
        // each credential is read once: a token that is cleared while the call starts is either used whole or not at all, never as "Bearer "
        var basic = Credentials(configuration);
        var token = configuration.AccessToken;
        CheckToken(token, basic is not null);
        if (token is not null && !request.Headers.Contains("Authorization"))
        {
            AddHeader(request, "Authorization", "Bearer " + token);
        }
    }

    /// <summary>
    /// Adds a header to the request after checking name and value; a header the request cannot carry (the platform keeps it for the
    /// content or the answer: Allow, Expires, Last-Modified, Content-*) is refused by name, never dropped.
    /// </summary>
    internal static void AddHeader(HttpRequestMessage request, string name, string value)
    {
        RequireHeaderName(name);
        RequireHeaderValue(name, value);
        if (!request.Headers.TryAddWithoutValidation(name, value))
        {
            throw new ArgumentException("the header '" + name + "' cannot be sent as a header of a request (it belongs to the content or to an answer); the call is refused");
        }
    }

    internal static void AddDefaultHeader(HttpRequestMessage request, string name, string value)
    {
        RequireNotManaged(name);
        AddHeader(request, name, value);
    }
}
