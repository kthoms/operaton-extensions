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

/// <summary>An HttpClient of the caller's own, answers cut short, settings changed after the construction, default headers.</summary>
public class CallerClientTests
{
    private static StubServer RedirectingStub(int status) => new(request =>
        request.Path.EndsWith("/elsewhere", StringComparison.Ordinal)
            ? Reply.Json("{}")
            : new Reply(status, Headers: new Dictionary<string, string> { ["Location"] = "/engine-rest/elsewhere" }));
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
        Assert.DoesNotContain("elsewhere", e.Message, StringComparison.Ordinal); // where the redirect led to is the caller's Location header, not a message
    }

    private sealed class RewritingHandler(Uri target, bool restore) : DelegatingHandler(new HttpClientHandler { AllowAutoRedirect = false })
    {
        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            var original = request.RequestUri;
            request.RequestUri = target;
            var response = await base.SendAsync(request, cancellationToken).ConfigureAwait(false);
            if (restore)
            {
                request.RequestUri = original;
            }

            return response;
        }
    }

    [Fact]
    public async Task AHandlerThatRewritesTheUrlIsNamedAsOneCauseAndRestoringTheUrlIsTheWayOut()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        var rewritten = new Uri(stub.BaseUrl + "/engine-rest/rewritten");

        using (var own = new HttpClient(new RewritingHandler(rewritten, restore: false)))
        using (var client = Helpers.Client(stub, o => o.HttpClient = own))
        {
            var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
            Assert.Contains("WAS SENT", e.Message, StringComparison.Ordinal); // the write succeeded, the message says so
            Assert.Contains("follows redirects", e.Message, StringComparison.Ordinal); // both causes are named
            Assert.Contains("handler of the HttpClient changed the URL", e.Message, StringComparison.Ordinal);
            Assert.Contains("restore request.RequestUri", e.Message, StringComparison.Ordinal);
        }

        var before = stub.Requests.Count;
        using (var own = new HttpClient(new RewritingHandler(rewritten, restore: true)))
        using (var client = Helpers.Client(stub, o => o.HttpClient = own))
        {
            await client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto());
            Assert.Equal(before + 1, stub.Requests.Count);
            Assert.EndsWith("/engine-rest/rewritten", stub.Requests.Last().RawUrl, StringComparison.Ordinal);
        }
    }

    [Theory]
    [InlineData(301)]
    [InlineData(302)]
    [InlineData(303)]
    public async Task AWriteRedirectedToItsOwnUrlIsRefusedBecauseTheMethodDiffers(int status)
    {
        // typical of a session or login proxy: the POST is answered with a redirect to the same URL, the HttpClient sends a GET there
        using var stub = new StubServer(request => request.Method == "POST"
            ? new Reply(status, Headers: new Dictionary<string, string> { ["Location"] = request.RawUrl })
            : Reply.Json("{}"));
        using var own = new HttpClient(new HttpClientHandler { AllowAutoRedirect = true });
        using var client = Helpers.Client(stub, o => o.HttpClient = own);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
        Assert.Contains("follows redirects", e.Message, StringComparison.Ordinal);
        Assert.Contains("POST", e.Message, StringComparison.Ordinal);
        Assert.Contains("GET", e.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task TheLocationOfAFollowedRedirectIsNotInTheMessageNorInTheTimeoutMessage()
    {
        using var stub = new StubServer(request => request.Path.EndsWith("/elsewhere", StringComparison.Ordinal)
            ? Reply.Json("{}")
            : new Reply(302, Headers: new Dictionary<string, string> { ["Location"] = "/engine-rest/elsewhere?token=S3CRET-loc" }));
        using var own = new HttpClient(new HttpClientHandler { AllowAutoRedirect = true });
        using var client = Helpers.Client(stub, o => o.HttpClient = own);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.DoesNotContain("S3CRET", e.ToString(), StringComparison.Ordinal);

        // a timeout after a redirect names the URL asked for, never the one a redirect led to, and no query
        using var slow = new StubServer(request => request.Path.EndsWith("/elsewhere", StringComparison.Ordinal)
            ? new Reply(200, "{}"u8.ToArray(), Delay: TimeSpan.FromSeconds(2))
            : new Reply(307, Headers: new Dictionary<string, string> { ["Location"] = "/engine-rest/elsewhere?token=S3CRET-loc" }));
        using var own2 = new HttpClient(new HttpClientHandler { AllowAutoRedirect = true });
        using var client2 = Helpers.Client(slow, o => { o.HttpClient = own2; o.Timeout = TimeSpan.FromMilliseconds(300); });
        var cancelled = await Assert.ThrowsAnyAsync<Exception>(() => client2.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.DoesNotContain("S3CRET", Helpers.Everything(cancelled), StringComparison.Ordinal);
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

    private static StubServer VersionStub() => new(_ => Reply.Json("""{"version":"x"}"""));

    private static readonly IReadOnlyDictionary<string, Func<Task>> SettingChecks = new Dictionary<string, Func<Task>>
    {
        ["BasePath"] = async () =>
        {
            using var first = VersionStub();
            using var second = VersionStub();
            using var client = Helpers.Client(first);
            var api = client.Api<IVersionApi>();
            await api.GetRestAPIVersionAsync();
            client.Configuration.BasePath = second.BaseUrl;
            await api.GetRestAPIVersionAsync();
            await api.GetRestAPIVersionAsync();
            client.Configuration.BasePath = first.BaseUrl;
            await api.GetRestAPIVersionAsync();
            Assert.Equal(2, first.Requests.Count);
            Assert.Equal(2, second.Requests.Count);
        },
        ["Timeout"] = async () =>
        {
            using var stub = new StubServer(_ => new Reply(200, Encoding.UTF8.GetBytes("""{"version":"x"}"""), Delay: TimeSpan.FromMilliseconds(700)));
            using var client = Helpers.Client(stub);
            var api = client.Api<IVersionApi>();
            client.Configuration.Timeout = TimeSpan.FromMilliseconds(200);
            var e = await Assert.ThrowsAnyAsync<TaskCanceledException>(() => api.GetRestAPIVersionAsync());
            Assert.IsType<TimeoutException>(e.InnerException);
            await Assert.ThrowsAnyAsync<TaskCanceledException>(() => api.GetRestAPIVersionAsync()); // and again, the second call
            client.Configuration.Timeout = TimeSpan.FromSeconds(10);
            await api.GetRestAPIVersionAsync();
            client.Configuration.Timeout = TimeSpan.Zero; // no deadline at all, and no 100 seconds of HttpClient either
            await api.GetRestAPIVersionAsync();
        },
        ["Username"] = () => BasicCredentialsAct(),
        ["Password"] = () => BasicCredentialsAct(),
        ["AccessToken"] = async () =>
        {
            using var stub = VersionStub();
            using var client = Helpers.Client(stub);
            var api = client.Api<IVersionApi>();
            await api.GetRestAPIVersionAsync();
            client.Configuration.AccessToken = "t-1";
            await api.GetRestAPIVersionAsync();
            await api.GetRestAPIVersionAsync();
            client.Configuration.AccessToken = "t-2";
            await api.GetRestAPIVersionAsync();
            client.Configuration.AccessToken = null!;
            await api.GetRestAPIVersionAsync();
            Assert.Equal(new[] { null, "Bearer t-1", "Bearer t-1", "Bearer t-2", null }, stub.Requests.Select(r => r.Header("Authorization")));
        },
        ["UserAgent"] = async () =>
        {
            using var stub = VersionStub();
            using var client = Helpers.Client(stub);
            var api = client.Api<IVersionApi>();
            await api.GetRestAPIVersionAsync();
            client.Configuration.UserAgent = "my-app/1";
            await api.GetRestAPIVersionAsync();
            await api.GetRestAPIVersionAsync();
            Assert.StartsWith("Kthoms.Operaton.RestClient/", stub.Requests[0].Header("User-Agent"), StringComparison.Ordinal);
            Assert.Equal("my-app/1", stub.Requests[1].Header("User-Agent")); // once, not in addition to the client's own
            Assert.Equal("my-app/1", stub.Requests[2].Header("User-Agent"));
        },
        ["DefaultHeaders"] = async () =>
        {
            using var stub = VersionStub();
            using var client = Helpers.Client(stub);
            var api = client.Api<IVersionApi>();
            client.Configuration.DefaultHeaders["X-One"] = "1";
            await api.GetRestAPIVersionAsync();
            client.Configuration.DefaultHeaders["X-One"] = "2";
            client.Configuration.DefaultHeaders["X-Two"] = "b";
            await api.GetRestAPIVersionAsync();
            client.Configuration.DefaultHeaders = new Dictionary<string, string> { ["X-Three"] = "c" };
            await api.GetRestAPIVersionAsync();
            Assert.Equal("1", stub.Requests[0].Header("X-One"));
            Assert.Equal("2", stub.Requests[1].Header("X-One"));
            Assert.Equal("b", stub.Requests[1].Header("X-Two"));
            Assert.Null(stub.Requests[2].Header("X-One"));
            Assert.Equal("c", stub.Requests[2].Header("X-Three"));
        },
    };

    private static async Task BasicCredentialsAct()
    {
        using var stub = VersionStub();
        using var client = Helpers.Client(stub);
        var api = client.Api<IVersionApi>();
        await api.GetRestAPIVersionAsync();
        client.Configuration.SetCredentials("demo", "pw-1");
        await api.GetRestAPIVersionAsync();
        await api.GetRestAPIVersionAsync();
        client.Configuration.SetCredentials("demo", "pw-2");
        await api.GetRestAPIVersionAsync();
        client.Configuration.ClearCredentials();
        await api.GetRestAPIVersionAsync();
        static string Basic(string password) => "Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:" + password));
        Assert.Equal(new[] { null, Basic("pw-1"), Basic("pw-1"), Basic("pw-2"), null }, stub.Requests.Select(r => r.Header("Authorization")));

        // and at the same time: parallel calls all carry them
        client.Configuration.SetCredentials("demo", "pw-3");
        await Task.WhenAll(Enumerable.Range(0, 20).Select(_ => api.GetRestAPIVersionAsync()));
        Assert.All(stub.Requests.Skip(5), r => Assert.Equal(Basic("pw-3"), r.Header("Authorization")));
    }

    [Fact]
    public void TheConfigurationHasExactlyTheSettingsThatActOnEveryCall()
    {
        // every public setting of the generated Configuration has a check below that shows its effect on a real request, the first
        // call and the second; a setting the generator adds, or one that is added again, fails here until it has one
        var actual = typeof(Kthoms.Operaton.RestClient.Client.Configuration)
            .GetProperties(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.DeclaredOnly)
            .Select(p => p.Name)
            .Order(StringComparer.Ordinal);
        Assert.Equal(SettingChecks.Keys.Order(StringComparer.Ordinal), actual);
        var methods = typeof(Kthoms.Operaton.RestClient.Client.Configuration)
            .GetMethods(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.DeclaredOnly)
            .Where(m => !m.IsSpecialName).Select(m => m.Name).Order(StringComparer.Ordinal);
        Assert.Equal(new[] { "ClearCredentials", "SetCredentials" }, methods); // user name and password are set together, the properties only read
        Assert.Empty(typeof(Kthoms.Operaton.RestClient.Client.IReadableConfiguration).GetProperties().Select(p => p.Name).Except(SettingChecks.Keys));
    }

    [Theory]
    [InlineData("BasePath")]
    [InlineData("Timeout")]
    [InlineData("Username")]
    [InlineData("AccessToken")]
    [InlineData("UserAgent")]
    [InlineData("DefaultHeaders")]
    public async Task EachSettingActsOnARealRequestAtTheFirstAndTheSecondCall(string setting) => await SettingChecks[setting]();

    [Fact]
    public void TheGeneratedApisHaveNoConstructorThatBuildsAnHttpClientOrTakesABasePath()
    {
        // the one way to configure is OperatonClient: the generated constructors needed a configuration of their own, left the 100 seconds of
        // HttpClient on, or could not work
        var apis = typeof(OperatonClient).Assembly.GetTypes().Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Api" && t is { IsClass: true, IsAbstract: false, IsNested: false }).ToList();
        Assert.Equal(52, apis.Count);
        foreach (var api in apis)
        {
            var constructors = api.GetConstructors();
            var only = Assert.Single(constructors);
            Assert.Equal(
                new[] { "ISynchronousClient", "IAsynchronousClient", "IReadableConfiguration" },
                only.GetParameters().Select(p => p.ParameterType.Name));
            Assert.DoesNotContain(api.GetInterfaces(), i => i == typeof(IDisposable));
        }

        var client = typeof(OperatonClient).Assembly.GetType("Kthoms.Operaton.RestClient.Client.ApiClient")!;
        Assert.False(client.IsPublic);
        Assert.Empty(client.GetConstructors(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Instance));
        Assert.Null(typeof(OperatonClient).Assembly.GetType("Kthoms.Operaton.RestClient.Client.GlobalConfiguration"));
    }

    private sealed class LoggingHandler : DelegatingHandler
    {
    }
    internal sealed class CutShortServer : IDisposable
    {
        private readonly TcpListener listener = new(IPAddress.Loopback, 0);
        private readonly CancellationTokenSource stop = new();
        private readonly Task loop;

        /// <summary>Sends <paramref name="head"/> and <paramref name="partial"/>, then closes the connection, or holds it open for <paramref name="hold"/>.</summary>
        public CutShortServer(string head, string partial, TimeSpan? hold = null)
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
                        if (hold is { } wait)
                        {
                            try
                            {
                                await Task.Delay(wait, stop.Token);
                            }
                            catch (OperationCanceledException)
                            {
                                // the test is over: the held connection is closed
                            }
                        }
                    }
                }
            });
        }

        public string BaseUrl => "http://127.0.0.1:" + ((IPEndPoint)listener.LocalEndpoint).Port + "/engine-rest";

        public void Dispose()
        {
            stop.Cancel();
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

        // the token and the headers are checked at the call, nothing is sent
        Assert.Throws<ArgumentException>(() => client.Configuration.SetCredentials("demo", null!)); // an incomplete pair cannot be set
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
