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

    internal static void RequireHeaderName(string name)
    {
        if (string.IsNullOrEmpty(name) || name.Any(c => c <= ' ' || c >= 127 || c == ':' || c == '(' || c == ')' || c == '"' || c == ';'))
        {
            throw new ArgumentException("a header name is empty or has characters a header name cannot have");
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
        if (value is null || value.Any(c => c is '\r' or '\n' or '\0'))
        {
            throw new ArgumentException("the value of the header '" + name + "' is null or has a line break (the value is not shown)");
        }
    }

    /// <summary>
    /// Basic credentials: a user name that is not empty and a password that is not null (an empty password is valid basic authentication),
    /// or neither; a bearer token: not empty, no blank or control character; not both.
    /// </summary>
    internal static void Check(string? username, string? password, string? token)
    {
        var basicStarted = username is not null || password is not null;
        if (basicStarted && (string.IsNullOrEmpty(username) || password is null))
        {
            throw new ArgumentException("incomplete basic credentials: a user name (not empty) and a password (null is none, an empty one is valid) are needed, a call without them would go out unauthenticated");
        }

        if (basicStarted)
        {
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

            if (username!.Contains(':', StringComparison.Ordinal))
            {
                throw new ArgumentException("the user name has a ':', which basic authentication cannot carry; the value is not shown");
            }
        }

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

    internal static void Apply(HttpRequestMessage request, IReadableConfiguration configuration)
    {
        Check(configuration.Username, configuration.Password, configuration.AccessToken);
        if (configuration.AccessToken is not null && !request.Headers.Contains("Authorization"))
        {
            request.Headers.TryAddWithoutValidation("Authorization", "Bearer " + configuration.AccessToken);
        }
    }

    internal static void AddDefaultHeader(HttpRequestMessage request, string name, string value)
    {
        RequireHeaderName(name);
        RequireNotManaged(name);
        RequireHeaderValue(name, value);
        request.Headers.TryAddWithoutValidation(name, value);
    }
}
