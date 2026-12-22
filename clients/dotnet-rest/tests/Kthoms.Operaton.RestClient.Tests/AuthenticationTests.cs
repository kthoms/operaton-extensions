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
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;

namespace Kthoms.Operaton.RestClient.Tests;

public class AuthenticationTests
{
    private static async Task<Recorded> Call(Action<OperatonClientOptions> configure)
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, configure);
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        return stub.Requests.Single();
    }

    [Fact]
    public async Task NoAuthenticationSendsNoAuthorizationHeader() =>
        Assert.Null((await Call(_ => { })).Header("Authorization"));

    [Fact]
    public async Task BasicIsSentAsUtf8()
    {
        var request = await Call(o => { o.Username = "demo"; o.Password = "päss wörd"; });
        Assert.Equal("Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:päss wörd")), request.Header("Authorization"));
    }

    [Fact]
    public async Task BearerIsSent() =>
        Assert.Equal("Bearer abc.def-1", (await Call(o => o.BearerToken = "abc.def-1")).Header("Authorization"));

    [Fact]
    public async Task ABearerTokenChangedAfterwardsIsUsedByTheNextCall()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, o => o.BearerToken = "one");
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        client.Configuration.AccessToken = "two";
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.Equal(new[] { "Bearer one", "Bearer two" }, stub.Requests.Select(r => r.Header("Authorization")));
    }

    [Fact]
    public async Task AnEmptyPasswordIsValidBasicAuthenticationAndIsSent()
    {
        var request = await Call(o => { o.Username = "demo"; o.Password = string.Empty; });
        Assert.Equal("Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:")), request.Header("Authorization"));

        // and the generated configuration takes it the same way, at the call
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub);
        client.Configuration.SetCredentials("demo", string.Empty);
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.Equal("Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:")), stub.Requests.Single().Header("Authorization"));
    }

    [Fact]
    public async Task ExtraHeadersAreSent() =>
        Assert.Equal("v", (await Call(o => o.Headers["X-Test"] = "v")).Header("X-Test"));

    public static TheoryData<string?, string?, string?> Incomplete => new()
    {
        { "demo", null, null },
        { null, string.Empty, null },
        { string.Empty, null, null },
        { string.Empty, string.Empty, null },
        { null, "hunter2pw", null },
        { string.Empty, "hunter2pw", null },
        { null, null, string.Empty },
        { null, null, "   " },
        { "demo", "hunter2pw", "hunter2tok" },
        { null, null, "hunter2 tok" },
        { null, null, "hunter2\r\ntok" },
    };

    [Theory]
    [MemberData(nameof(Incomplete))]
    public void IncompleteOrInconsistentCredentialsAreRefusedAndNeverEchoed(string? user, string? password, string? token)
    {
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { Username = user, Password = password, BearerToken = token }));
        foreach (var secret in new[] { password, token })
        {
            if (!string.IsNullOrWhiteSpace(secret))
            {
                Assert.DoesNotContain(secret, e.ToString(), StringComparison.Ordinal);
            }
        }
    }

    [Fact]
    public async Task IncompleteCredentialsOfTheGeneratedConfigurationAreRefusedBeforeASend()
    {
        using var stub = new StubServer();
        foreach (var configure in new Action<Configuration>[]
        {
            c => c.AccessToken = string.Empty,
            c => c.AccessToken = "a b",
            c => { c.SetCredentials("demo", "secret"); c.AccessToken = "token"; },
        })
        {
            var configuration = new Configuration { BasePath = stub.BaseUrl };
            configure(configuration);
            var api = Helpers.VersionApi(configuration);
            await Assert.ThrowsAsync<ArgumentException>(() => api.GetRestAPIVersionAsync());
        }

        // an incomplete pair cannot be set at all: user name and password change together
        var configured = new Configuration { BasePath = stub.BaseUrl };
        Assert.Throws<ArgumentException>(() => configured.SetCredentials("demo", null!));
        Assert.Throws<ArgumentException>(() => configured.SetCredentials(string.Empty, "secret"));
        Assert.Throws<ArgumentException>(() => configured.SetCredentials("a:b", "secret"));
        Assert.Null(configured.Username);
        Assert.Null(configured.Password);
        Assert.Empty(stub.Requests);
    }

    [Fact]
    public async Task ChangingTheCredentialsWhileCallsRunNeverSendsTheUserOfOnePairWithThePasswordOfAnother()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub);
        client.Configuration.SetCredentials("user-a", "pass-a");
        var api = client.Api<IVersionApi>();
        using var stop = new CancellationTokenSource();
        var swapper = Task.Run(() =>
        {
            for (var i = 0; !stop.IsCancellationRequested; i++)
            {
                client.Configuration.SetCredentials(i % 2 == 0 ? "user-b" : "user-a", i % 2 == 0 ? "pass-b" : "pass-a");
            }
        });
        await Task.WhenAll(Enumerable.Range(0, 200).Select(_ => api.GetRestAPIVersionAsync()));
        await stop.CancelAsync();
        await swapper;
        var pairs = stub.Requests.Select(r => Encoding.UTF8.GetString(Convert.FromBase64String(r.Header("Authorization")!["Basic ".Length..]))).Distinct().Order().ToList();
        Assert.All(pairs, pair => Assert.Contains(pair, new[] { "user-a:pass-a", "user-b:pass-b" }));
    }

    [Fact]
    public void AHeaderValueWithALineBreakIsRefusedWithoutEchoingIt()
    {
        var options = new OperatonClientOptions();
        options.Headers["X-Key"] = "hunter2\r\nx";
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(options));
        Assert.DoesNotContain("hunter2", e.ToString(), StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("http://user:hunter2@localhost:8080/engine-rest")]
    [InlineData("http://hunter2@localhost:8080/engine-rest")]
    [InlineData("http://localhost:8080/engine-rest?hunter2=abc")]
    [InlineData("http://localhost:8080/engine-rest#hunter2")]
    [InlineData("ftp://localhost/engine-rest")]
    [InlineData("localhost:8080/engine-rest")]
    [InlineData("")]
    public void ABaseUrlWithUserInfoQueryOrFragmentIsRefusedWithoutEchoingIt(string baseUrl)
    {
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { BaseUrl = baseUrl }));
        Assert.DoesNotContain("hunter2", e.ToString(), StringComparison.Ordinal);
    }

    [Fact]
    public void EveryPublicWayToSetABaseUrlIsChecked()
    {
        // the ways there are: the options (when the value is set, so no text form of them can show it), the factory, the configuration
        const string bad = "http://user:hunter2@localhost/engine-rest";
        var options = new OperatonClientOptions();
        var e = Assert.Throws<ArgumentException>(() => options.BaseUrl = bad);
        Assert.DoesNotContain("hunter2", e.ToString(), StringComparison.Ordinal);
        Assert.DoesNotContain("hunter2", options.ToString(), StringComparison.Ordinal);
        Assert.DoesNotContain("hunter2", Newtonsoft.Json.JsonConvert.SerializeObject(options), StringComparison.Ordinal);
        Assert.DoesNotContain("hunter2", System.Text.Json.JsonSerializer.Serialize(options), StringComparison.Ordinal);
        Assert.Throws<ArgumentException>(() => new Configuration { BasePath = bad });
        using var client = new OperatonClient(new OperatonClientOptions());
        Assert.Throws<ArgumentException>(() => client.Configuration.BasePath = bad);
        Assert.DoesNotContain("hunter2", client.ToString(), StringComparison.Ordinal);
    }

    [Fact]
    public void ABaseUrlWithWhiteSpaceAroundItIsRefused()
    {
        foreach (var bad in new[] { " http://localhost/engine-rest", "http://localhost/engine-rest ", "http://localhost/engine-rest\n", "\thttp://localhost/engine-rest" })
        {
            Assert.Throws<ArgumentException>(() => new OperatonClientOptions { BaseUrl = bad });
            Assert.Throws<ArgumentException>(() => new Configuration { BasePath = bad });
        }
    }

    [Fact]
    public async Task NoSecretAppearsInAnyErrorOrInToString()
    {
        const string password = "pw-S3CRET-xyz";
        const string token = "tok-S3CRET-xyz";
        foreach (var configure in new Action<OperatonClientOptions>[] { o => { o.Username = "demo"; o.Password = password; }, o => o.BearerToken = token })
        {
            var errors = new List<Exception>();
            foreach (var reply in new Reply?[]
            {
                Reply.Json("""{"type":"RestException","message":"nope"}""", 404),
                Reply.Text("<html>proxy</html>", "text/html", 502),
                Reply.Text("<html>login</html>", "text/html"),
                new Reply(302, null, Headers: new Dictionary<string, string> { ["Location"] = "http://elsewhere/login" }),
                null,
            })
            {
                using var stub = new StubServer(reply is null ? _ => Reply.Json("{}") : _ => reply);
                using var client = Helpers.Client(stub, o =>
                {
                    configure(o);
                    if (reply is null)
                    {
                        o.Timeout = TimeSpan.FromMilliseconds(1);
                        stub.Handler = _ => Reply.Json("{}") with { Delay = TimeSpan.FromSeconds(3) };
                    }
                });
                var e = await Record.ExceptionAsync(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
                Assert.NotNull(e);
                errors.Add(e);
                foreach (var text in new[] { Helpers.Everything(e), client.ToString()!, client.Configuration.ToString()!, ToStringOf(stub) })
                {
                    Assert.DoesNotContain("S3CRET", text, StringComparison.Ordinal);
                }
            }

            // a connection that is refused
            var options = new OperatonClientOptions { BaseUrl = "http://127.0.0.1:1/engine-rest", Timeout = TimeSpan.FromSeconds(5) };
            configure(options);
            Assert.DoesNotContain("S3CRET", options.ToString(), StringComparison.Ordinal);
            using var refused = new OperatonClient(options);
            var failure = await Record.ExceptionAsync(() => refused.Api<IVersionApi>().GetRestAPIVersionAsync());
            Assert.NotNull(failure);
            Assert.DoesNotContain("S3CRET", Helpers.Everything(failure), StringComparison.Ordinal);
            Assert.True(errors.Count == 5);
        }
    }

    private static string ToStringOf(StubServer stub) => string.Join("\n", stub.Requests.Select(r => r.RawUrl));

    [Fact]
    public async Task AcceptAndUserAgentAreSentOnceAndAcceptCannotBeConfigured()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        Assert.Throws<ArgumentException>(() => Helpers.Client(stub, o => o.Headers["Accept"] = "application/hal+json"));
        using var client = Helpers.Client(stub, o => o.Headers["User-Agent"] = "my-app/1");
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        var request = stub.Requests.Single();
        Assert.Equal("my-app/1", request.Header("User-Agent")); // replaces the client's own, not in addition to it
        Assert.Equal("application/json", request.Header("Accept"));

        client.Configuration.DefaultHeaders["Accept"] = "application/hal+json";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Single(stub.Requests);
    }

    private sealed class MarkingHandler : DelegatingHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            request.Headers.TryAddWithoutValidation("X-Trace", "from-the-handler");
            return base.SendAsync(request, cancellationToken);
        }
    }

    [Fact]
    public async Task AHandlerOfTheCallerAndTheCredentialsOfTheClientBothApply()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var own = new HttpClient(new MarkingHandler { InnerHandler = new HttpClientHandler { AllowAutoRedirect = false } });
        using var client = Helpers.Client(stub, o =>
        {
            o.HttpClient = own;
            o.Username = "demo";
            o.Password = "pw";
        });
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        var request = stub.Requests.Single();
        Assert.Equal("Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:pw")), request.Header("Authorization"));
        Assert.Equal("from-the-handler", request.Header("X-Trace"));
    }

    [Fact]
    public async Task TheDefaultAuthorizationOfTheCallersHttpClientIsKeptWithoutCredentialsAndReplacedByTheClientsOwn()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var own = new HttpClient();
        own.DefaultRequestHeaders.TryAddWithoutValidation("Authorization", "Bearer theirs");
        using (var plain = Helpers.Client(stub, o => o.HttpClient = own))
        {
            await plain.Api<IVersionApi>().GetRestAPIVersionAsync();
        }

        using (var withBearer = Helpers.Client(stub, o => { o.HttpClient = own; o.BearerToken = "ours"; }))
        {
            await withBearer.Api<IVersionApi>().GetRestAPIVersionAsync();
        }

        using (var withBasic = Helpers.Client(stub, o => { o.HttpClient = own; o.Username = "demo"; o.Password = "pw"; }))
        {
            await withBasic.Api<IVersionApi>().GetRestAPIVersionAsync();
        }

        Assert.Equal(
            new[] { "Bearer theirs", "Bearer ours", "Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:pw")) },
            stub.Requests.Select(r => r.Header("Authorization"))); // one header each, never two
    }

    [Fact]
    public async Task TheHandlerSettingsOfTheCallerDoNotRemoveTheCredentialsOfTheClient()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, o =>
        {
            o.Username = "demo";
            o.Password = "pw";
            o.ConfigureHandler = h =>
            {
                h.Credentials = new System.Net.NetworkCredential("other", "other-pw");
                h.PreAuthenticate = true;
                h.UseDefaultCredentials = false;
            };
        });
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.Equal("Basic " + Convert.ToBase64String(Encoding.UTF8.GetBytes("demo:pw")), stub.Requests.Single().Header("Authorization"));
    }
}
