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

/// <summary>The options of <see cref="OperatonClient"/>. Nothing here is printed by <see cref="ToString"/> except the base URL.</summary>
public sealed class OperatonClientOptions
{
    /// <summary>The REST root, for example <c>http://localhost:8080/engine-rest</c> or <c>https://host/engine-rest/engine/default</c>. No user info, query or fragment.</summary>
    public string BaseUrl
    {
        get => baseUrl;
        // checked when it is set: an unsafe value (with user info) is never stored, so no text form of the options can show it
        set => baseUrl = OperatonBaseUrl.Validate(value);
    }

    private string baseUrl = OperatonRestApi.DefaultBaseUrl;

    /// <summary>The user name of basic authentication; needs <see cref="Password"/>.</summary>
    public string? Username { get; set; }

    /// <summary>The password of basic authentication; needs <see cref="Username"/>. Sent as UTF-8.</summary>
    [Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]
    public string? Password { get; set; }

    /// <summary>A bearer token (for example behind a gateway); not together with basic authentication.</summary>
    [Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]
    public string? BearerToken { get; set; }

    /// <summary>The deadline of every call, answer included; <see cref="TimeSpan.Zero"/> for none.</summary>
    public TimeSpan Timeout { get; set; } = OperatonRestApi.DefaultTimeout;

    /// <summary>
    /// Your own <see cref="HttpClient"/> (for example from <c>IHttpClientFactory</c>, with a retry handler). It is not disposed by the
    /// client, and its settings apply, and its own <c>Timeout</c> applies as well. A redirect it follows ends the call with an error that names the host the redirect led to (a write never counts as done from another URL).
    /// Without one the client creates its own: no redirects, no cookies, no timeout of its own besides <see cref="Timeout"/>.
    /// </summary>
    [Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]
    public HttpClient? HttpClient { get; set; }

    /// <summary>
    /// Changes the handler of the <see cref="HttpClient"/> the client creates (a proxy, client certificates, a certificate validation
    /// callback, ...). The client sets <c>AllowAutoRedirect = false</c> and <c>UseCookies = false</c> after it, whatever the function
    /// did, so a redirect can never make a write succeed. Prefer it to <see cref="HttpClient"/>, which the client cannot inspect for that.
    /// Not together with <see cref="HttpClient"/>.
    /// </summary>
    [Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]
    public Action<HttpClientHandler>? ConfigureHandler { get; set; }

    /// <summary>Headers of every call. Authentication has its own options.</summary>
    [Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]
    public IDictionary<string, string> Headers { get; } = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);

    /// <inheritdoc />
    public override string ToString() => "OperatonClientOptions { BaseUrl = " + BaseUrl + " }";
}
