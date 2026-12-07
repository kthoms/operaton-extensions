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

using System;
using System.Net.Http.Headers;
using System.Text;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>How the client authenticates against the engine's REST API. Secrets are redacted in <see cref="object.ToString"/>.</summary>
public abstract class ClientAuth
{
    private protected ClientAuth()
    {
    }

    /// <summary>HTTP basic authentication.</summary>
    public static ClientAuth Basic(string username, string password)
    {
        ArgumentException.ThrowIfNullOrEmpty(username);
        ArgumentNullException.ThrowIfNull(password);
        if (username.Contains(':', StringComparison.Ordinal))
        {
            throw new ArgumentException("a basic-auth user name must not contain ':'", nameof(username));
        }

        return new BasicAuth(username, password);
    }

    /// <summary>Bearer token authentication (for example an OAuth2 access token).</summary>
    public static ClientAuth Bearer(string token)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(token);
        return new BearerAuth(token);
    }

    internal abstract AuthenticationHeaderValue Header();

    private sealed class BasicAuth(string username, string password) : ClientAuth
    {
        internal override AuthenticationHeaderValue Header() =>
            new("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes($"{username}:{password}")));

        public override string ToString() => $"Basic({username}, ***)";
    }

    private sealed class BearerAuth(string token) : ClientAuth
    {
        internal override AuthenticationHeaderValue Header() => new("Bearer", token);

        public override string ToString() => "Bearer(***)";
    }
}
