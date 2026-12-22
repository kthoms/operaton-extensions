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

using System.Net;
using System.Net.Sockets;
using System.Text;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>Rules 31 to 34: an HttpClient of the caller's own, answers cut short, settings changed after the construction, default headers.</summary>
public class CallerClientTests
{
    private static StubServer RedirectingStub(int status) => new(request =>
        request.Path.EndsWith("/elsewhere", StringComparison.Ordinal)
            ? Reply.Json("{}")
            : new Reply(status, Headers: new Dictionary<string, string> { ["Location"] = "/engine-rest/elsewhere" }));

    // rule 31
    [Theory]
    [InlineData(302, "GET")]
    [InlineData(302, "POST")]
    [InlineData(307, "POST")]
    [InlineData(307, "DELETE")]
    [InlineData(301, "POST")]
    [InlineData(308, "POST")]
    public async Task AnHttpClientOfTheCallersOwnThatFollowsRedirectsNeverMakesOneSucceed(int status, string verb)
    {
        using var stub = RedirectingStub(status);
        using var own = new HttpClient(new HttpClientHandler { AllowAutoRedirect = true });
        using var client = Helpers.Client(stub, o => o.HttpClient = own);
        Task call = verb switch
        {
            "GET" => client.Api<IVersionApi>().GetRestAPIVersionAsync(),
            "POST" => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()),
            _ => client.Api<IDeploymentApi>().DeleteDeploymentAsync("d"),
        };
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => call);
        Assert.Contains("follows redirects", e.Message, StringComparison.Ordinal);
        Assert.Contains("/engine-rest/elsewhere", e.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task AnHandlerChainOfTheCallersOwnLikeTheOneOfAnHttpClientFactoryIsDetectedToo()
    {
        using var stub = RedirectingStub(307);
        var chain = new LoggingHandler { InnerHandler = new HttpClientHandler { AllowAutoRedirect = true } };
        using var own = new HttpClient(chain);
        using var client = Helpers.Client(stub, o => o.HttpClient = own);
        await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
    }

    [Theory]
    [InlineData(302)]
    [InlineData(307)]
    public async Task AnHttpClientOfTheCallersOwnThatDoesNotFollowGetsTheRedirectAsTheApiError(int status)
    {
        using var stub = RedirectingStub(status);
        using var own = new HttpClient(new HttpClientHandler { AllowAutoRedirect = false });
        using var client = Helpers.Client(stub, o => o.HttpClient = own);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
        Assert.Equal(status, e.Status);
        Assert.Contains(e.Headers, h => h.Key == "Location");
        Assert.Single(stub.Requests);
    }

    [Fact]
    public async Task TheFunctionThatChangesOurHandlerRunsAndCannotTurnRedirectsOrCookiesOn()
    {
        using var stub = RedirectingStub(307);
        var seen = new List<HttpClientHandler>();
        using var client = Helpers.Client(stub, o => o.ConfigureHandler = handler =>
        {
            seen.Add(handler);
            handler.UseProxy = false; // what a caller usually wants here: a proxy, certificates
            handler.AllowAutoRedirect = true;
            handler.UseCookies = true;
        });
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
        Assert.Equal(307, e.Status);
        Assert.Single(stub.Requests); // the redirect was not followed
        var handler = Assert.Single(seen);
        Assert.False(handler.AllowAutoRedirect);
        Assert.False(handler.UseCookies);
        Assert.False(handler.UseProxy); // and the rest of what the function set stays
    }

    [Fact]
    public void AnHttpClientAndAHandlerFunctionTogetherAreRefused()
    {
        using var own = new HttpClient();
        Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { HttpClient = own, ConfigureHandler = _ => { } }));
    }

    [Fact]
    public void TheConfigurationHasExactlyTheSettingsThatDoSomething()
    {
        // every public setting of the generated Configuration, and why it is there; a setting that does nothing is removed by
        // postprocess.sh, so a new one the generator adds shows up here
        var expected = new[]
        {
            "AccessToken",                      // the bearer token, read at every call
            "BasePath",                         // the REST root, checked when set
            "ClientCertificates",               // applied to the handler the client creates (refused loudly with an HttpClient of your own)
            "DefaultHeader",                    // the obsolete name of DefaultHeaders
            "DefaultHeaders",                   // sent with every request, checked at the call
            "Password",                         // basic authentication
            "Proxy",                            // applied to the handler the client creates
            "RemoteCertificateValidationCallback", // applied to the handler the client creates
            "Timeout",                          // the deadline of a call, checked when set
            "UseDefaultCredentials",            // applied to the handler the client creates
            "UserAgent",                        // the User-Agent header
            "Username",                         // basic authentication
        };
        var actual = typeof(Kthoms.Operaton.RestClient.Client.Configuration)
            .GetProperties(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.DeclaredOnly)
            .Select(p => p.Name)
            .Order(StringComparer.Ordinal);
        Assert.Equal(expected, actual);
        var methods = typeof(Kthoms.Operaton.RestClient.Client.Configuration)
            .GetMethods(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.DeclaredOnly)
            .Where(m => !m.IsSpecialName).Select(m => m.Name).Order(StringComparer.Ordinal);
        Assert.Empty(methods);
        Assert.Empty(typeof(Kthoms.Operaton.RestClient.Client.IReadableConfiguration).GetProperties().Select(p => p.Name).Except(expected.Append("Timeout")));
    }

    private sealed class LoggingHandler : DelegatingHandler
    {
    }

    // rule 32
    private sealed class CutShortServer : IDisposable
    {
        private readonly TcpListener listener = new(IPAddress.Loopback, 0);
        private readonly Task loop;

        public CutShortServer(string head, string partial)
        {
            listener.Start();
            loop = Task.Run(async () =>
            {
                while (true)
                {
                    TcpClient connection;
                    try
                    {
                        connection = await listener.AcceptTcpClientAsync();
                    }
                    catch (Exception e) when (e is ObjectDisposedException or SocketException or InvalidOperationException)
                    {
                        return;
                    }

                    using (connection)
                    {
                        var stream = connection.GetStream();
                        var buffer = new byte[8192];
                        _ = await stream.ReadAsync(buffer);
                        var bytes = Encoding.Latin1.GetBytes(head + "\r\n\r\n" + partial);
                        await stream.WriteAsync(bytes);
                    }
                }
            });
        }

        public string BaseUrl => "http://127.0.0.1:" + ((IPEndPoint)listener.LocalEndpoint).Port + "/engine-rest";

        public void Dispose()
        {
            listener.Stop();
            loop.Wait(TimeSpan.FromSeconds(5));
        }
    }

    [Theory]
    [InlineData("model")]
    [InlineData("binary")]
    public async Task TheStatusOfAnErrorSurvivesABodyThatIsCutShort(string kind)
    {
        using var server = new CutShortServer("HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nContent-Length: 500", "upstream said: partial");
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(10) });
        Task call = kind == "model" ? client.Api<IVersionApi>().GetRestAPIVersionAsync() : client.Api<IProcessDefinitionApi>().GetProcessDefinitionDiagramAsync("x");
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => call);
        Assert.Equal(502, e.Status);
        Assert.Equal("upstream said: partial", e.Body);
        Assert.NotNull(e.InnerException);
        Assert.Contains("cut short", e.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task TheStatusAndLocationOfARedirectSurviveABodyThatIsCutShort()
    {
        using var server = new CutShortServer("HTTP/1.1 302 Found\r\nLocation: /elsewhere\r\nContent-Length: 500", "moved");
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(10) });
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
        Assert.Equal(302, e.Status);
        Assert.Equal("moved", e.Body);
        Assert.NotNull(e.InnerException);
        Assert.Contains(e.Headers, h => h.Key == "Location");
    }

    [Fact]
    public async Task A2xxAnswerThatIsCutShortIsTheApiErrorWithTheReadErrorAsCause()
    {
        using var server = new CutShortServer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500", "{\"version\":\"2");
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(10) });
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(200, e.Status);
        Assert.Equal("{\"version\":\"2", e.Body);
        Assert.IsAssignableFrom<IOException>(e.InnerException?.InnerException ?? e.InnerException);
    }

    // rule 33
    [Fact]
    public async Task SettingsChangedAfterTheConstructionAreCheckedAgain()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub);
        foreach (var bad in new[] { "http://user:S3CRET@localhost/engine-rest", "http://localhost/engine-rest?token=S3CRET", "http://localhost/engine-rest#S3CRET", "ftp://localhost/x", "" })
        {
            var e = Assert.ThrowsAny<ArgumentException>(() => client.Configuration.BasePath = bad);
            Assert.DoesNotContain("S3CRET", e.ToString(), StringComparison.Ordinal);
        }

        Assert.ThrowsAny<ArgumentException>(() => client.Configuration.Timeout = TimeSpan.FromSeconds(-5));

        // credentials and headers are checked at the call, nothing is sent
        client.Configuration.Username = "demo";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        client.Configuration.Username = null!;
        client.Configuration.AccessToken = "to\r\nken";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        client.Configuration.AccessToken = null!;
        client.Configuration.DefaultHeaders["X-Test"] = "a\r\nb: c";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        client.Configuration.DefaultHeaders.Clear();
        Assert.Empty(stub.Requests);
        Assert.Equal("x", (await client.Api<IVersionApi>().GetRestAPIVersionAsync()).Version); // and it still works
    }

    [Fact]
    public void TheBaseUrlOfTheGeneratedApiClientAndOfTheApiObjectsIsCheckedWhenItIsSet()
    {
        Assert.Throws<ArgumentException>(() => new ApiClient("http://u:p@localhost/"));
        Assert.Throws<ArgumentException>(() => new VersionApi("http://localhost/?q=1"));
        var api = new Configuration { BasePath = "http://localhost/engine-rest" };
        Assert.Throws<ArgumentException>(() => api.BasePath = "http://u:S3CRET@localhost/");
    }

    // rule 34
    [Fact]
    public async Task TheDefaultHeadersOfTheCallersOwnClientAreInNoTextFormOrErrorMessage()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"type":"X","message":"gone"}""", 404));
        using var own = new HttpClient();
        own.DefaultRequestHeaders.TryAddWithoutValidation("Authorization", "Bearer S3CRET-own");
        own.DefaultRequestHeaders.TryAddWithoutValidation("X-Api-Key", "S3CRET-key");
        var options = new OperatonClientOptions { BaseUrl = stub.BaseUrl, HttpClient = own };
        using var client = new OperatonClient(options);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        var shown = new[]
        {
            options.ToString(), client.ToString(), client.Configuration.ToString()!, client.Api<IVersionApi>().ToString()!, e.Message, e.ToString(),
            Newtonsoft.Json.JsonConvert.SerializeObject(options), System.Text.Json.JsonSerializer.Serialize(options),
        };
        Assert.All(shown, text => Assert.DoesNotContain("S3CRET", text, StringComparison.Ordinal));
        Assert.Equal("Bearer S3CRET-own", stub.Requests.Single().Header("Authorization")); // and they are sent
    }
}
