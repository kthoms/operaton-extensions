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
    public async Task ExtraHeadersAreSent() =>
        Assert.Equal("v", (await Call(o => o.Headers["X-Test"] = "v")).Header("X-Test"));

    public static TheoryData<string?, string?, string?> Incomplete => new()
    {
        { "demo", null, null },
        { "demo", string.Empty, null },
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
            c => c.Username = "demo",
            c => c.Password = "secret",
            c => c.AccessToken = string.Empty,
            c => c.AccessToken = "a b",
            c => { c.Username = "demo"; c.Password = "secret"; c.AccessToken = "token"; },
        })
        {
            var configuration = new Configuration { BasePath = stub.BaseUrl };
            configure(configuration);
            var api = new VersionApi(configuration);
            await Assert.ThrowsAsync<ArgumentException>(() => api.GetRestAPIVersionAsync());
        }

        Assert.Empty(stub.Requests);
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
        const string bad = "http://user:hunter2@localhost/engine-rest";
        Assert.Throws<ArgumentException>(() => new Configuration { BasePath = bad });
        Assert.Throws<ArgumentException>(() => new ApiClient(bad));
        Assert.Throws<ArgumentException>(() => new VersionApi(bad));
        Assert.Throws<ArgumentException>(() => new VersionApi(new Configuration { BasePath = "http://localhost/engine-rest" }) { Configuration = new Configuration { BasePath = bad } });
        using var http = new HttpClient();
        Assert.Throws<ArgumentException>(() => new ApiClient(http, bad));
        Assert.Throws<ArgumentException>(() => new VersionApi(http, bad));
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
}
