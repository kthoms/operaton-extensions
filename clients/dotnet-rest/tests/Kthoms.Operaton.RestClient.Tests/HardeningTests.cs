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
using System.Reflection;
using System.Text;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>The checks of the third review round: one test per finding, each shown to fail on the code before it.</summary>
public class HardeningTests
{
    // ---------------------------------------------------------------- rule 64: credentials are read once per call

    private sealed class CountingConfiguration : Configuration
    {
        private int reads;
        private readonly Func<int, string?> token;

        public CountingConfiguration(Func<int, string?> token) => this.token = token;

        public int Reads => Volatile.Read(ref reads);

        public override string? AccessToken
        {
            get => token(Interlocked.Increment(ref reads));
            set => throw new InvalidOperationException("not used");
        }
    }

    [Fact]
    public async Task TheTokenIsReadOnceByACallSoOneThatIsClearedWhileTheCallStartsNeverGoesOutAsAnEmptyBearer()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        // the first read gives a token, every later read none: a call that reads twice sends "Bearer " + null
        var configuration = new CountingConfiguration(n => n == 1 ? "tok" : null) { BasePath = stub.BaseUrl };
        await Helpers.VersionApi(configuration).GetRestAPIVersionAsync();
        Assert.Equal("Bearer tok", stub.Requests.Single().Header("Authorization"));
        Assert.Equal(1, configuration.Reads);
    }

    [Fact]
    public async Task ATokenClearedAndSetWhileCallsRunNeverGoesOutEmptyAndCredentialsNeverMixed()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, o => o.BearerToken = "tok");
        using var stop = new CancellationTokenSource();
        var flipper = Task.Run(() =>
        {
            while (!stop.IsCancellationRequested)
            {
                client.Configuration.AccessToken = null;
                client.Configuration.AccessToken = "tok";
            }
        });
        var api = client.Api<IVersionApi>();
        await Task.WhenAll(Enumerable.Range(0, 200).Select(_ => Task.Run(() => api.GetRestAPIVersionAsync())));
        stop.Cancel();
        await flipper;
        var headers = stub.Requests.Select(r => r.Header("Authorization")).ToList();
        Assert.Equal(200, headers.Count);
        Assert.All(headers, h => Assert.True(h is null or "Bearer tok", "the Authorization header was '" + h + "'"));
    }

    // ---------------------------------------------------------------- the credentials cannot be overridden

    [Fact]
    public void TheCredentialMembersOfTheConfigurationAreNotVirtual()
    {
        // a subclass that overrode Username and Password was ignored: the call went out unauthenticated
        foreach (var name in new[] { "Username", "Password" })
        {
            var getter = typeof(Configuration).GetProperty(name)!.GetMethod!;
            Assert.True(!getter.IsVirtual || getter.IsFinal, name + " must not be overridable"); // a plain implementation of the interface is virtual and final
        }

        foreach (var name in new[] { nameof(Configuration.SetCredentials), nameof(Configuration.ClearCredentials) })
        {
            Assert.False(typeof(Configuration).GetMethod(name)!.IsVirtual, name + " must not be overridable");
        }
    }

    // ---------------------------------------------------------------- what can be null says so

    [Fact]
    public void WhatCanBeNullIsDeclaredNullable()
    {
        var context = new NullabilityInfoContext();
        foreach (var (type, name) in new[]
        {
            (typeof(Configuration), "Username"), (typeof(Configuration), "Password"), (typeof(Configuration), "AccessToken"), (typeof(Configuration), "UserAgent"),
            (typeof(IReadableConfiguration), "Username"), (typeof(IReadableConfiguration), "Password"), (typeof(IReadableConfiguration), "AccessToken"),
            (typeof(ApiResponse<string>), "RawContent"), (typeof(IApiResponse), "RawContent"),
        })
        {
            Assert.Equal(NullabilityState.Nullable, context.Create(type.GetProperty(name)!).ReadState);
        }
    }

    [Fact]
    public void TheOperationsThatMayAnswerNoContentDeclareANullableResult()
    {
        var file = Path.Combine(SourceModel.ExtensionFolder, "src", "Kthoms.Operaton.RestClient", "output", "no-content-operations.txt");
        var names = File.ReadAllLines(file).Where(l => !l.StartsWith('#') && l.Length > 0).ToList();
        Assert.Equal(18, names.Count); // 15 of the document with a 204 next to a typed 2xx, and the three text operations
        var context = new NullabilityInfoContext();
        var interfaces = typeof(OperatonClient).Assembly.GetTypes().Where(t => t.IsInterface && t.Namespace == "Kthoms.Operaton.RestClient.Api" && t.Name.EndsWith("ApiAsync", StringComparison.Ordinal)).ToList();
        foreach (var name in names)
        {
            var methods = interfaces.Select(i => i.GetMethod(name + "Async")).Where(m => m is not null && m.ReturnType.IsGenericType).ToList();
            Assert.True(methods.Count > 0, "no generic method " + name + "Async in " + interfaces.Count + " interfaces");
            foreach (var method in methods)
            {
                var info = context.Create(method!.ReturnParameter);
                Assert.Equal(NullabilityState.Nullable, info.GenericTypeArguments[0].ReadState);
                var raw = interfaces.Select(i => i.GetMethod(name + "WithHttpInfoAsync")).First(m => m is not null && m.DeclaringType == method.DeclaringType)!;
                Assert.Equal(NullabilityState.Nullable, context.Create(raw.ReturnParameter).GenericTypeArguments[0].GenericTypeArguments[0].ReadState);
            }
        }
    }

    // ---------------------------------------------------------------- Multimap and the headers of an answer

    [Fact]
    public void NoGeneratedSourceThrowsNotImplementedException()
    {
        var folder = Path.Combine(SourceModel.ExtensionFolder, "src", "Kthoms.Operaton.RestClient");
        foreach (var file in Directory.GetFiles(folder, "*.cs", SearchOption.AllDirectories).Where(f => !f.Contains("/obj/", StringComparison.Ordinal) && !f.Contains("/bin/", StringComparison.Ordinal)))
        {
            Assert.DoesNotContain("NotImplementedException", File.ReadAllText(file), StringComparison.Ordinal);
        }
    }

    [Fact]
    public void TheMultimapWorksWhereTheGeneratorLeftThreeMembersUnimplemented()
    {
        var map = new Multimap<string, string>(StringComparer.OrdinalIgnoreCase) { { "A", "1" }, { "A", "2" }, { "B", "3" } };
        Assert.Equal(2, map.ToList().Count);
        Assert.Equal(2, map.Count(x => true));
        var pair = new KeyValuePair<string, IList<string>>("a", new List<string> { "1", "2" });
        var same = map.Contains(pair);
        var shorter = map.Contains(new KeyValuePair<string, IList<string>>("a", new List<string> { "1" }));
        var unknown = map.Contains(new KeyValuePair<string, IList<string>>("zz", new List<string> { "1" }));
        Assert.True(same);
        Assert.False(shorter);
        Assert.False(unknown);
        var array = new KeyValuePair<string, IList<string>>[3];
        map.CopyTo(array, 1);
        Assert.Null(array[0].Key);
        Assert.Equal(new[] { "A", "B" }, array.Skip(1).Select(p => p.Key).Order(StringComparer.Ordinal));
        Assert.False(map.Remove(new KeyValuePair<string, IList<string>>("A", new List<string> { "9" })));
        Assert.True(map.Remove(pair));
        Assert.False(map.ContainsKey("a"));
        Assert.Single(map);
    }

    [Fact]
    public async Task TheHeadersOfAnAnswerAreFoundWithoutRegardToCaseAndCanBeListed()
    {
        using var stub = new StubServer(r => r.Path.EndsWith("/fail", StringComparison.Ordinal)
            ? new Reply(500, Encoding.UTF8.GetBytes("""{"type":"X","message":"m"}"""), "application/json", new Dictionary<string, string> { ["X-Request-Id"] = "r1" })
            : new Reply(200, Encoding.UTF8.GetBytes("""{"version":"x"}"""), "application/json", new Dictionary<string, string> { ["X-Request-Id"] = "r2" }));
        using var client = Helpers.Client(stub);
        var ok = await client.Api<IVersionApi>().GetRestAPIVersionWithHttpInfoAsync();
        Assert.Equal("r2", ok.Headers["x-request-id"].Single());
        Assert.Equal("r2", ok.Headers["X-REQUEST-ID"].Single());
        Assert.Contains(ok.Headers.ToList(), h => string.Equals(h.Key, "X-Request-Id", StringComparison.OrdinalIgnoreCase));

        var fail = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IDeploymentApi>().GetDeploymentAsync("fail"));
        Assert.Equal("r1", fail.Headers["x-request-id"].Single());
        Assert.True(fail.Headers.TryGetValue("X-REQUEST-ID", out var values) && values.Single() == "r1");
        Assert.NotEmpty(fail.Headers.ToList());

        // an answer that cannot be read: its headers too
        using var broken = new StubServer(_ => new Reply(200, Encoding.UTF8.GetBytes("<html>"), "application/json", new Dictionary<string, string> { ["X-Request-Id"] = "r3" }));
        using var other = Helpers.Client(broken);
        var unreadable = await Assert.ThrowsAsync<OperatonApiException>(() => other.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal("r3", unreadable.Headers["x-request-id"].Single());
    }

    // ---------------------------------------------------------------- rule 62: a lone surrogate is never sent as U+FFFD

    private const string Lone = "a\ud800";

    [Fact]
    public async Task ALoneSurrogateInAPathAQueryAFormFieldOrABodyIsRefusedBeforeAnythingIsSent()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var instances = client.Api<IProcessInstanceApi>();
        await Assert.ThrowsAsync<ArgumentException>(() => instances.GetProcessInstanceVariableAsync("1", Lone));
        await Assert.ThrowsAsync<ArgumentException>(() => instances.DeleteProcessInstanceVariableAsync("1", Lone));
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IProcessDefinitionApi>().GetProcessDefinitionsAsync(key: Lone));
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IDeploymentApi>().CreateDeploymentAsync(deploymentName: Lone, data: OperatonFile.FromText("a.txt", "x")));
        await Assert.ThrowsAsync<ArgumentException>(() => instances.ModifyProcessInstanceVariablesAsync("1", new PatchVariablesDto(modifications: new() { [Lone] = new VariableValueDto("x", "String") })));
        await Assert.ThrowsAsync<ArgumentException>(() => instances.ModifyProcessInstanceVariablesAsync("1", new PatchVariablesDto(modifications: new() { ["k"] = new VariableValueDto(Lone, "String") })));
        Assert.Empty(stub.Requests);
    }

    [Fact]
    public async Task APairOfSurrogatesIsNotALoneOneAndArrivesAsTheCharacter()
    {
        using var stub = new StubServer(r => r.Path.EndsWith("/process-definition", StringComparison.Ordinal) ? Reply.Json("[]") : Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        const string smile = "a\U0001F600b";
        await client.Api<IProcessInstanceApi>().ModifyProcessInstanceVariablesAsync("1", new PatchVariablesDto(modifications: new() { [smile] = new VariableValueDto(smile, "String") }));
        await client.Api<IProcessDefinitionApi>().GetProcessDefinitionsAsync(key: smile);
        await client.Api<IProcessInstanceApi>().GetProcessInstanceVariableAsync("1", smile);
        Assert.Equal(smile, Helpers.Json(stub.Requests[0].BodyText)["modifications"]![smile]!["value"]!.ToString());
        Assert.Equal("key=a%F0%9F%98%80b", stub.Requests[1].Query);
        Assert.EndsWith("/variables/a%F0%9F%98%80b", stub.Requests[2].Path, StringComparison.Ordinal);
    }

    // ---------------------------------------------------------------- a header value outside ASCII

    [Fact]
    public async Task AHeaderValueOutsideAsciiIsRefusedByNameNeverSentAltered()
    {
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { BaseUrl = "http://127.0.0.1:1", Headers = { ["X-Name"] = "Jürgen" } }));
        Assert.Contains("X-Name", e.Message, StringComparison.Ordinal);
        Assert.DoesNotContain("Jürgen", e.Message, StringComparison.Ordinal);

        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        client.Configuration.DefaultHeaders["X-Name"] = "Jürgen";
        var failed = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Contains("X-Name", failed.Message, StringComparison.Ordinal);
        Assert.Empty(stub.Requests);

        client.Configuration.DefaultHeaders["X-Name"] = "plain ~ text\twith tab";
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.Equal("plain ~ text\twith tab", stub.Requests.Single().Header("X-Name"));
    }

    // ---------------------------------------------------------------- rule 59: a caller's Content-Type never damages a body

    [Theory]
    [InlineData("application/json")]
    [InlineData("application/x-www-form-urlencoded")]
    [InlineData("text/plain")]
    public async Task AContentTypeOfTheCallerIsRefusedByNameOnAMultipartAndOnAJsonOperation(string type)
    {
        Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { BaseUrl = "http://127.0.0.1:1", Headers = { ["Content-Type"] = type } }));

        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        client.Configuration.DefaultHeaders["Content-Type"] = type;
        var upload = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IDeploymentApi>().CreateDeploymentAsync(data: OperatonFile.FromText("a.bpmn", "x")));
        Assert.Contains("Content-Type", upload.Message, StringComparison.Ordinal);
        var json = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IProcessInstanceApi>().ModifyProcessInstanceVariablesAsync("1", new PatchVariablesDto()));
        Assert.Contains("Content-Type", json.Message, StringComparison.Ordinal);
        Assert.Empty(stub.Requests);

        // without it the upload is multipart with its boundary
        client.Configuration.DefaultHeaders.Clear();
        await client.Api<IDeploymentApi>().CreateDeploymentAsync(data: OperatonFile.FromText("a.bpmn", "x"));
        Assert.StartsWith("multipart/form-data; boundary=", stub.Requests.Single().Header("Content-Type"), StringComparison.Ordinal);
    }

    // ---------------------------------------------------------------- rule 60: an unknown field of a request never disappears

    [Fact]
    public void AMisspelledFieldOfARequestModelDoesNotCompile()
    {
        const string good = "using Kthoms.Operaton.RestClient.Model; public static class C { public static object M() => new HistoricProcessInstanceQueryDto { ProcessDefinitionKey = \"k\" }; }";
        ReadmeTests.Compile(good, program: false);
        const string misspelled = "using Kthoms.Operaton.RestClient.Model; public static class C { public static object M() => new HistoricProcessInstanceQueryDto { ProcessDefinitionKeyy = \"k\" }; }";
        Assert.ThrowsAny<Exception>(() => ReadmeTests.Compile(misspelled, program: false));
    }

    [Fact]
    public void NoRequestTakesAnUntypedBodyAndNoModelKeepsUnknownFields()
    {
        var assembly = typeof(OperatonClient).Assembly;
        foreach (var api in assembly.GetTypes().Where(t => t.IsInterface && t.Namespace == "Kthoms.Operaton.RestClient.Api"))
        {
            foreach (var parameter in api.GetMethods().SelectMany(m => m.GetParameters()).Where(p => p.Name!.EndsWith("Dto", StringComparison.Ordinal)))
            {
                Assert.True(parameter.ParameterType.Namespace == "Kthoms.Operaton.RestClient.Model" || parameter.ParameterType.IsGenericType,
                    api.Name + " takes an untyped body " + parameter.Name + " of " + parameter.ParameterType);
            }
        }

        foreach (var model in assembly.GetTypes().Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Model" && t.IsClass))
        {
            Assert.DoesNotContain(model.GetProperties(), p => p.GetCustomAttributes().Any(a => a.GetType().Name == "JsonExtensionDataAttribute"));
            Assert.Null(model.GetProperty("AdditionalProperties"));
        }

        // the serializer of the requests refuses what is unknown too: a body read back from JSON with a misspelled field is an error
        Assert.Throws<Newtonsoft.Json.JsonSerializationException>(() => Newtonsoft.Json.JsonConvert.DeserializeObject<HistoricProcessInstanceQueryDto>(
            """{"processDefinitionKeyy":"k"}""", new Newtonsoft.Json.JsonSerializerSettings { MissingMemberHandling = Newtonsoft.Json.MissingMemberHandling.Error }));
    }

    // ---------------------------------------------------------------- rule 53a: a wrong shape inside is an error too

    [Theory]
    [InlineData("[[]]")]
    [InlineData("[[{}]]")]
    [InlineData("[1]")]
    [InlineData("[\"x\"]")]
    [InlineData("[null]")]
    public async Task AnAnswerWithAnArrayOrAScalarWhereAModelIsDueInAListIsAnError(string body)
    {
        using var stub = new StubServer(_ => Reply.Json(body));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IProcessDefinitionApi>().GetProcessDefinitionsAsync());
        Assert.Equal(200, e.Status);
    }

    [Theory]
    [InlineData("""[{"processInstance":[]}]""")]
    [InlineData("""[{"processInstance":[1]}]""")]
    [InlineData("""[{"processInstance":"x"}]""")]
    [InlineData("""[{"execution":[[]]}]""")]
    public async Task AnAnswerWithAnArrayWhereANestedModelIsDueIsAnError(string body)
    {
        using var stub = new StubServer(_ => Reply.Json(body));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IMessageApi>().DeliverMessageAsync(new CorrelationMessageDto(messageName: "m")));
        Assert.Equal(200, e.Status);
    }

    [Fact]
    public async Task ANestedModelAndAnEmptyListAreFine()
    {
        using var stub = new StubServer(r => r.Method == "POST" ? Reply.Json("""[{"resultType":"ProcessDefinition","processInstance":{"id":"1"}}]""") : Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        Assert.Empty(await client.Api<IProcessDefinitionApi>().GetProcessDefinitionsAsync());
        var result = await client.Api<IMessageApi>().DeliverMessageAsync(new CorrelationMessageDto(messageName: "m"));
        Assert.Equal("1", result!.Single().ProcessInstance.Id);
    }

    // ---------------------------------------------------------------- rule 66: every status outside 2xx is an error

    private sealed class StatusServer : IDisposable
    {
        private readonly TcpListener listener = new(IPAddress.Loopback, 0);

        public StatusServer(int status)
        {
            listener.Start();
            _ = Task.Run(async () =>
            {
                try
                {
                    for (; ; )
                    {
                        using var accepted = await listener.AcceptTcpClientAsync();
                        var stream = accepted.GetStream();
                        var buffer = new byte[8192];
                        var seen = new StringBuilder();
                        while (!seen.ToString().Contains("\r\n\r\n", StringComparison.Ordinal))
                        {
                            var n = await stream.ReadAsync(buffer);
                            if (n == 0)
                            {
                                break;
                            }

                            seen.Append(Encoding.Latin1.GetString(buffer, 0, n));
                        }

                        var reply = Encoding.ASCII.GetBytes("HTTP/1.1 " + status + " Odd\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                        await stream.WriteAsync(reply);
                    }
                }
                catch (Exception e) when (e is ObjectDisposedException or SocketException or InvalidOperationException or IOException)
                {
                    // the listener is stopped by Dispose
                }
            });
        }

        public string BaseUrl => "http://127.0.0.1:" + ((IPEndPoint)listener.LocalEndpoint).Port;

        public void Dispose() => listener.Stop();
    }

    [Theory]
    [InlineData(100)]
    [InlineData(199)]
    [InlineData(300)]
    [InlineData(304)]
    [InlineData(399)]
    [InlineData(600)]
    [InlineData(999)]
    public async Task EveryStatusOutsideTwoHundredIsAnErrorForAnOperationWithAndWithoutAResult(int status)
    {
        using var server = new StatusServer(status);
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl + "/engine-rest", Timeout = TimeSpan.FromSeconds(10) });
        var withResult = await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        var without = await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IDeploymentApi>().DeleteDeploymentAsync("1"));
        foreach (var e in new[] { withResult, without })
        {
            Assert.True(e is OperatonApiException { Status: var s } && s == status || e is HttpRequestException, "status " + status + " gave " + e);
        }
    }

    // ---------------------------------------------------------------- rule 58: no user info and no query in a refusal

    [Fact]
    public async Task NoMessageAboutAUrlShowsUserInfoOrAQuery()
    {
        foreach (var url in new[] { "http://user:SECRETPW@host/engine-rest", "http://host/engine-rest?token=SECRETTOKEN", "http://host/engine-rest#SECRETFRAG", " http://host/engine-rest?x=SECRETTOKEN", "ftp://user:SECRETPW@host/x" })
        {
            var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { BaseUrl = url }));
            Assert.DoesNotContain("SECRET", Helpers.Everything(e), StringComparison.Ordinal);
            var set = Assert.Throws<ArgumentException>(() => new Configuration().BasePath = url);
            Assert.DoesNotContain("SECRET", Helpers.Everything(set), StringComparison.Ordinal);
        }

        // a failed send: the refusal of the connection names no query either
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = "http://127.0.0.1:1/engine-rest", Timeout = TimeSpan.FromSeconds(10) });
        var refused = await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IProcessDefinitionApi>().GetProcessDefinitionsAsync(key: "SECRETQUERY"));
        Assert.DoesNotContain("SECRETQUERY", Helpers.Everything(refused), StringComparison.Ordinal);

        // the low-level send with a query in the path
        var options = new RequestOptions();
        var api = new ApiClient(new HttpClient());
        var configuration = new Configuration { BasePath = "http://127.0.0.1:1/engine-rest" };
        var low = await Assert.ThrowsAnyAsync<Exception>(() => api.GetAsync<string>("/x?token=SECRETLOW", options, configuration));
        Assert.DoesNotContain("SECRETLOW", Helpers.Everything(low), StringComparison.Ordinal);
    }
}
