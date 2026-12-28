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

namespace Kthoms.Operaton.RestClient;

/// <summary>A user name and a password as one immutable value, so that no call can read the user name of one pair with the password of another.</summary>
internal sealed class BasicCredentials
{
    private BasicCredentials(string username, string password)
    {
        Username = username;
        Password = password;
    }

    internal string Username { get; }

    internal string Password { get; }

    /// <summary>Creates the pair, or refuses one that cannot be sent (see <see cref="OperatonAuthentication.CheckBasic"/>).</summary>
    internal static BasicCredentials Create(string? username, string? password)
    {
        OperatonAuthentication.CheckBasic(username, password);
        return new BasicCredentials(username!, password!);
    }

    /// <inheritdoc />
    public override string ToString() => "BasicCredentials { }";
}
