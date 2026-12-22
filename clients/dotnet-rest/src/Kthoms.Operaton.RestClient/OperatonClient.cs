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

using System.Collections.Concurrent;
using Kthoms.Operaton.RestClient.Client;

namespace Kthoms.Operaton.RestClient;

/// <summary>
/// The entry to the API: <c>client.Api&lt;IProcessDefinitionApi&gt;()</c> gives the operations of one tag of the REST API
/// (the generated <c>*Api</c> classes and their interfaces), all sharing one HTTP client and one configuration.
/// </summary>
public sealed class OperatonClient : IDisposable
{
    private static readonly ConcurrentDictionary<Type, Type> Implementations = new();

    private readonly ApiClient apiClient;
    private readonly HttpClient? ownedHttpClient;

    /// <summary>Creates a client; refuses options that are incomplete, unsafe or not representable.</summary>
    public OperatonClient(OperatonClientOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        var baseUrl = OperatonBaseUrl.Validate(options.BaseUrl);
        OperatonAuthentication.Check(options.Username, options.Password, options.BearerToken);
        var timeout = OperatonRestApi.RequireTimeout(options.Timeout);
        if (options.HttpClient is not null && options.ConfigureHandler is not null)
        {
            throw new ArgumentException("HttpClient and ConfigureHandler are both set: ConfigureHandler changes the handler of the client this library creates, which an HttpClient of your own replaces");
        }

        foreach (var header in options.Headers)
        {
            OperatonAuthentication.RequireHeaderName(header.Key);
            OperatonAuthentication.RequireNotManaged(header.Key);
            OperatonAuthentication.RequireHeaderValue(header.Key, header.Value);
        }

        Configuration = new Configuration
        {
            BasePath = baseUrl,
            Timeout = timeout,
            // the generated properties are not annotated as nullable, and null is their "not set"
            AccessToken = options.BearerToken!,
            UserAgent = "Kthoms.Operaton.RestClient/" + (typeof(OperatonClient).Assembly.GetName().Version?.ToString(3) ?? "unknown"),
        };
        if (options.Username is not null || options.Password is not null)
        {
            Configuration.SetCredentials(options.Username!, options.Password!);
        }

        foreach (var header in options.Headers)
        {
            Configuration.DefaultHeaders[header.Key] = header.Value;
        }

        if (options.HttpClient is not null)
        {
            apiClient = new ApiClient(options.HttpClient);
        }
        else
        {
            var handler = new HttpClientHandler();
            options.ConfigureHandler?.Invoke(handler);

            // last, whatever the function of the caller did: a redirect never makes a write succeed, and no cookie is kept between calls
            handler.AllowAutoRedirect = false;
            handler.UseCookies = false;
            ownedHttpClient = new HttpClient(handler) { Timeout = System.Threading.Timeout.InfiniteTimeSpan };
            apiClient = new ApiClient(ownedHttpClient);
        }
    }

    /// <summary>The configuration every API of this client shares; the base path, the timeout, the token, the headers and the user agent can be changed, and user name and password together with <c>SetCredentials</c>, with effect on the calls that start afterwards.</summary>
    public Configuration Configuration { get; }

    /// <summary>One API of the REST API, as an interface (<c>IDeploymentApi</c>) or a class (<c>DeploymentApi</c>).</summary>
    public T Api<T>()
        where T : class, IApiAccessor
    {
        var implementation = Implementations.GetOrAdd(typeof(T), Find);
        return (T)Activator.CreateInstance(implementation, apiClient, apiClient, Configuration)!;
    }

    /// <summary>Disposes the HTTP client the client created; one you passed is left alone.</summary>
    public void Dispose() => ownedHttpClient?.Dispose();

    /// <inheritdoc />
    public override string ToString() => "OperatonClient { BaseUrl = " + Configuration.BasePath + " }";

    private static Type Find(Type requested)
    {
        if (requested is { IsClass: true, IsAbstract: false })
        {
            return requested;
        }

        var found = typeof(OperatonClient).Assembly.GetTypes()
            .Where(t => t is { IsClass: true, IsAbstract: false } && requested.IsAssignableFrom(t) && t.Namespace == "Kthoms.Operaton.RestClient.Api")
            .ToList();
        return found.Count == 1
            ? found[0]
            : throw new ArgumentException(requested.Name + " is not one of the generated APIs (" + found.Count + " implementations found)");
    }
}
