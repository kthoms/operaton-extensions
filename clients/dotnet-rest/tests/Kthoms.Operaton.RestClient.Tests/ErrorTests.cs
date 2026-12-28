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

using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;

namespace Kthoms.Operaton.RestClient.Tests;

public class ErrorTests
{
    [Fact]
    public async Task AnEngineErrorHasStatusBodyTypeAndMessage()
    {
        const string body = """{"type":"InvalidRequestException","message":"Process instance with id x does not exist"}""";
        using var stub = new StubServer(_ => Reply.Json(body, 404));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IProcessInstanceApi>().GetProcessInstanceAsync("x"));
        Assert.Equal(404, e.Status);
        Assert.Equal(body, e.Body);
        Assert.Equal("InvalidRequestException", e.EngineType);
        Assert.Equal("Process instance with id x does not exist", e.EngineMessage);
        Assert.Contains("404", e.Message, StringComparison.Ordinal);
        Assert.Contains("does not exist", e.Message, StringComparison.Ordinal);
        Assert.IsAssignableFrom<ApiException>(e);
    }

    [Theory]
    [InlineData("2030-01-23T13:42:42.000+0200")]
    [InlineData("2030-01-23T13:42:42.000+02:00")]
    [InlineData("2030-01-23T13:42:42Z")]
    [InlineData("2030-01-23")]
    [InlineData("1.50")]
    public async Task AnEngineMessageThatLooksLikeADateStaysTheTextTheEngineSent(string message)
    {
        using var stub = new StubServer(_ => Reply.Json("{\"type\":\"T\",\"message\":\"" + message + "\"}", 400));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IProcessInstanceApi>().GetProcessInstanceAsync("x"));
        Assert.Equal(message, e.EngineMessage);
        Assert.Contains(message, e.Message, StringComparison.Ordinal);
    }

    [Theory]
    [InlineData(400)]
    [InlineData(401)]
    [InlineData(500)]
    [InlineData(503)]
    public async Task ABodyThatIsNotJsonIsKeptAndTheStatusIsNotLost(int status)
    {
        using var stub = new StubServer(_ => Reply.Text("<html>Bad gateway</html>", "text/html", status));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(status, e.Status);
        Assert.Equal("<html>Bad gateway</html>", e.Body);
        Assert.Null(e.EngineType);
        Assert.Null(e.EngineMessage);
    }

    [Fact]
    public async Task AnEmptyErrorBodyIsAnError()
    {
        using var stub = new StubServer(_ => new Reply(404));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(404, e.Status);
        Assert.Equal(string.Empty, e.Body);
    }

    [Theory]
    [InlineData(301)]
    [InlineData(302)]
    [InlineData(307)]
    [InlineData(308)]
    public async Task ARedirectIsNotFollowedAndRaisesWithStatusAndLocation(int status)
    {
        using var other = new StubServer();
        using var stub = new StubServer(_ => new Reply(status, null, Headers: new Dictionary<string, string> { ["Location"] = other.Origin + "/login" }));
        using var client = Helpers.Client(stub, o => o.BearerToken = "tok");
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IDeploymentApi>().CreateDeploymentAsync(data: OperatonFile.FromText("a.bpmn", "<x/>")));
        Assert.Equal(status, e.Status);
        Assert.Equal(other.Origin + "/login", e.Headers["Location"].Single());
        Assert.Single(stub.Requests);
        Assert.Empty(other.Requests);
    }

    [Fact]
    public async Task AnAnswerThatCannotBeReadNamesStatusUrlAndBodyAndKeepsTheParsersErrorAsCause()
    {
        using var stub = new StubServer(_ => Reply.Text("<html>please log in</html>", "text/html"));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(200, e.Status);
        Assert.Contains("200", e.Message, StringComparison.Ordinal);
        Assert.Contains(stub.BaseUrl + "/version", e.Message, StringComparison.Ordinal);
        Assert.Contains("please log in", e.Message, StringComparison.Ordinal);
        Assert.Equal("<html>please log in</html>", e.Body);
        Assert.IsAssignableFrom<Newtonsoft.Json.JsonException>(e.InnerException);

        stub.Handler = _ => Reply.Json("""{"version": """);
        var broken = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(200, broken.Status);
        Assert.NotNull(broken.InnerException);
    }

    [Fact]
    public async Task ARefusedConnectionKeepsItsOwnException()
    {
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = "http://127.0.0.1:1/engine-rest" });
        await Assert.ThrowsAsync<HttpRequestException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
    }

    [Fact]
    public async Task ACancelledCallIsCancelled()
    {
        using var stub = new StubServer(_ => Reply.Json("{}") with { Delay = TimeSpan.FromSeconds(5) });
        using var client = Helpers.Client(stub);
        using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(100));
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync(cts.Token));
    }
}
