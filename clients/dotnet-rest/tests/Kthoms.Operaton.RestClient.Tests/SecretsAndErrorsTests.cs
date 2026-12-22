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
using System.Text;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>What a printed object shows, what an unreadable answer is, what a connection error says.</summary>
public class SecretsAndErrorsTests
{
    private const string Secret = "hunter2-S3CRET";

    [Fact]
    public void NoTextOrSerializedFormOfAnOptionsClientConfigurationOrApiShowsASecret()
    {
        var options = new OperatonClientOptions { BaseUrl = "http://localhost:8080/engine-rest", Username = "demo", Password = Secret + "-pw" };
        options.Headers["X-Api-Key"] = Secret + "-header";
        var tokenOptions = new OperatonClientOptions { BearerToken = Secret + "-token" };
        tokenOptions.Headers["X-Api-Key"] = Secret + "-header";
        using var basic = new OperatonClient(options);
        using var bearer = new OperatonClient(tokenOptions);
        var shown = new List<string>();
        var loopsIgnored = new Newtonsoft.Json.JsonSerializerSettings { ReferenceLoopHandling = Newtonsoft.Json.ReferenceLoopHandling.Ignore, Error = (_, a) => a.ErrorContext.Handled = true };
        foreach (var o in new[] { options, tokenOptions })
        {
            shown.Add(o.ToString());
            shown.Add(Newtonsoft.Json.JsonConvert.SerializeObject(o));
            shown.Add(System.Text.Json.JsonSerializer.Serialize(o));
        }

        foreach (var c in new[] { basic, bearer })
        {
            shown.Add(c.ToString());
            shown.Add(c.Configuration.ToString()!);
            shown.Add(Newtonsoft.Json.JsonConvert.SerializeObject(c.Configuration, loopsIgnored));
            shown.Add(System.Text.Json.JsonSerializer.Serialize(c.Configuration));
            shown.Add(c.Api<ITaskApi>().ToString()!);
            shown.Add(c.Api<TaskApi>().Configuration.ToString()!);
            shown.Add(Newtonsoft.Json.JsonConvert.SerializeObject(c.Api<ITaskApi>(), loopsIgnored));
        }

        Assert.All(shown, text => Assert.DoesNotContain(Secret, text, StringComparison.Ordinal));
        Assert.Contains("localhost", string.Join(' ', shown), StringComparison.Ordinal); // the checks look at real text
    }
    public static IEnumerable<object[]> Shapes() => new[]
    {
        new object[] { "model", "version" },
        new object[] { "list of models", "tasks" },
        new object[] { "list of strings", "topics" },
        new object[] { "map", "variables" },
    };

    private static Task Call(OperatonClient client, string shape) => shape switch
    {
        "model" => client.Api<IVersionApi>().GetRestAPIVersionAsync(),
        "tasks" => client.Api<ITaskApi>().GetTasksAsync(),
        "topics" => client.Api<IExternalTaskApi>().GetTopicNamesAsync(),
        "variables" => client.Api<IProcessInstanceApi>().GetProcessInstanceVariablesAsync("x"),
        _ => throw new ArgumentException(shape),
    };

    public static IEnumerable<object[]> Unreadable()
    {
        // body, content type, the shapes it is unreadable for
        var all = new[] { "model", "tasks", "topics", "variables" };
        var bodies = new (string Name, byte[] Body, string Type, string[] Shapes)[]
        {
            ("null", "null"u8.ToArray(), "application/json", all),
            ("empty body", Array.Empty<byte>(), "application/json", all),
            ("html", "<html>login</html>"u8.ToArray(), "text/html", all),
            ("string for an object", "\"text\""u8.ToArray(), "application/json", all),
            ("number", "42"u8.ToArray(), "application/json", all),
            ("object for a list", "{}"u8.ToArray(), "application/json", new[] { "tasks", "topics" }),
            ("array for a map or a model", "[]"u8.ToArray(), "application/json", new[] { "model", "variables" }),
            ("array of a string for a map or a model", "[\"x\"]"u8.ToArray(), "application/json", new[] { "model", "variables" }),
            ("array of numbers for strings", "[1,{}]"u8.ToArray(), "application/json", new[] { "topics" }),
            ("bad UTF-8", new byte[] { (byte)'{', (byte)'"', (byte)'a', (byte)'"', (byte)':', (byte)'"', 0xff, 0xfe, (byte)'"', (byte)'}' }, "application/json", new[] { "model" }),
            ("bad UTF-8 in a list", new byte[] { (byte)'[', (byte)'"', 0xc3, 0x28, (byte)'"', (byte)']' }, "application/json", new[] { "topics" }),
            ("unknown charset", "{}"u8.ToArray(), "application/json; charset=no-such-charset", all),
            ("truncated", "{\"version\":"u8.ToArray(), "application/json", all),
        };
        foreach (var b in bodies)
        {
            foreach (var shape in b.Shapes)
            {
                yield return new object[] { b.Name, shape, Convert.ToBase64String(b.Body), b.Type };
            }
        }
    }

    [Theory]
    [MemberData(nameof(Unreadable))]
    public async Task A2xxAnswerThatDoesNotFitTheResultIsTheApiErrorNeverAnEmptyResult(string name, string shape, string base64, string contentType)
    {
        _ = name;
        var body = Convert.FromBase64String(base64);
        using var stub = new StubServer(_ => new Reply(200, body, contentType));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => Call(client, shape));
        Assert.Equal(200, e.Status);
        Assert.NotNull(e.InnerException); // the parser's error
        Assert.Contains(stub.Origin, e.Message, StringComparison.Ordinal); // the URL
        Assert.Contains("200", e.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task ValidJsonThatDoesNotFitTheTypeNamesStatusUrlBodyAndCause()
    {
        const string body = """{"deploymentTime":"yesterday","id":"d1"}""";
        using var stub = new StubServer(_ => Reply.Json(body));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IDeploymentApi>().GetDeploymentAsync("d1"));
        Assert.Equal(200, e.Status);
        Assert.Equal(body, e.Body);
        Assert.Contains("/engine-rest/deployment/d1", e.Message, StringComparison.Ordinal);
        Assert.Contains("yesterday", e.Message, StringComparison.Ordinal);
        Assert.NotNull(e.InnerException);
    }

    [Fact]
    public async Task AValidEmptyListAndAnEmptyMapAreResults()
    {
        using var stub = new StubServer(r => Reply.Json(r.Path.EndsWith("/task", StringComparison.Ordinal) ? "[]" : "{}"));
        using var client = Helpers.Client(stub);
        Assert.Empty(await client.Api<ITaskApi>().GetTasksAsync());
        Assert.Empty(await client.Api<IProcessInstanceApi>().GetProcessInstanceVariablesAsync("x"));
    }

    [Fact]
    public async Task NoContentIsANullResultWhereTheResultIsOptionalAndAnEmpty200IsAnError()
    {
        using var stub = new StubServer(r => r.Path.EndsWith("/complete", StringComparison.Ordinal) ? new Reply(204) : new Reply(200));
        using var client = Helpers.Client(stub);
        Assert.Null(await client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
        await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().GetTasksAsync());
    }
    [Fact]
    public async Task AnOperationWithoutAResultThatIsAnsweredWithAWebPageIsTheApiError()
    {
        using var stub = new StubServer(_ => Reply.Text("<html><form>Login</form></html>", "text/html; charset=utf-8"));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IDeploymentApi>().DeleteDeploymentAsync("d1"));
        Assert.Equal(200, e.Status);
        Assert.Contains("Login", e.Body, StringComparison.Ordinal);
        Assert.Contains("web page", e.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task AnOperationWithoutAResultAnsweredWithNoContentOrEmptyIsFine()
    {
        foreach (var reply in new[] { new Reply(204), new Reply(200) })
        {
            using var stub = new StubServer(_ => reply);
            using var client = Helpers.Client(stub);
            await client.Api<IDeploymentApi>().DeleteDeploymentAsync("d1");
        }
    }

    [Fact]
    public async Task ABinaryOrTextResultAnsweredWithAWebPageStaysAResult()
    {
        // the known limitation of the README: a login page cannot be told from the answer of such an operation
        using var stub = new StubServer(_ => Reply.Text("<html>Login</html>", "text/html"));
        using var client = Helpers.Client(stub);
        Assert.Equal("<html>Login</html>", await client.Api<ITaskApi>().GetDeployedFormAsync("t1"));
    }
    [Theory]
    [InlineData("http://127.0.0.1:{0}/engine-rest")]
    [InlineData("http://localhost:{0}/engine-rest")]
    public async Task ARefusedConnectionNamesItsReasonAndTheTarget(string template)
    {
        var probe = new System.Net.Sockets.TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var port = ((IPEndPoint)probe.LocalEndpoint).Port;
        probe.Stop();
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = string.Format(System.Globalization.CultureInfo.InvariantCulture, template, port), Timeout = TimeSpan.FromSeconds(10) });
        var e = await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        var chain = Chain(e);
        Assert.Contains("refused", chain, StringComparison.OrdinalIgnoreCase);
        Assert.Contains(port.ToString(System.Globalization.CultureInfo.InvariantCulture), chain, StringComparison.Ordinal);
    }

    [Fact]
    public async Task AnUnknownHostNamesTheHost()
    {
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = "http://no-such-host.invalid/engine-rest", Timeout = TimeSpan.FromSeconds(20) });
        var e = await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Contains("no-such-host.invalid", Chain(e), StringComparison.Ordinal);
    }

    private static string Chain(Exception e)
    {
        var parts = new List<string>();
        for (var current = e; current is not null; current = current.InnerException!)
        {
            parts.Add(current.GetType().Name + ": " + current.Message);
            if (current.InnerException is null)
            {
                break;
            }
        }

        return string.Join(" <- ", parts);
    }
    [Theory]
    [InlineData("/")]
    [InlineData("//")]
    public async Task ATrailingSlashGivesNoDoubleSlashWhateverWayTheClientIsBuilt(string slash)
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, o => o.BaseUrl = stub.BaseUrl + slash);
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        var configuration = new Configuration { BasePath = stub.BaseUrl + slash };
        await Helpers.VersionApi(configuration).GetRestAPIVersionAsync();
        client.Configuration.BasePath = stub.BaseUrl + slash;
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.All(stub.Requests, r => Assert.Equal("/engine-rest/version", r.Path));
        Assert.Equal(3, stub.Requests.Count);
    }

    [Theory]
    [InlineData("Content-Type")]
    [InlineData("content-type")]
    [InlineData("CONTENT-LENGTH")]
    [InlineData("Authorization")]
    [InlineData("host")]
    public void AHeaderTheClientSetsItselfCannotBeConfigured(string name)
    {
        using var stub = new StubServer();
        var e = Assert.Throws<ArgumentException>(() => Helpers.Client(stub, o => o.Headers[name] = "x"));
        Assert.Contains(name, e.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task AManagedHeaderPutIntoTheGeneratedConfigurationIsRefusedAtTheCallAndNeverSentTwice()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        client.Configuration.DefaultHeaders["content-type"] = "text/plain";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto()));
        Assert.Empty(stub.Requests);
    }

    [Fact]
    public async Task TheBodyOfAPostHasExactlyOneContentType()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub, o => o.Headers["X-Other"] = "1");
        await client.Api<ITaskApi>().CompleteAsync("t", new CompleteTaskDto());
        var request = stub.Requests.Single();
        Assert.Equal("application/json; charset=utf-8", request.Header("Content-Type")); // one value, not two
        Assert.Equal("1", request.Header("X-Other"));
    }
    [Fact]
    public async Task BasicCredentialsAreUtf8()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub, o => { o.Username = "jürgen"; o.Password = "päss€"; });
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        var header = stub.Requests.Single().Header("Authorization")!;
        Assert.StartsWith("Basic ", header, StringComparison.Ordinal);
        Assert.Equal("jürgen:päss€", Encoding.UTF8.GetString(Convert.FromBase64String(header[6..])));
    }

    [Theory]
    [InlineData("tökén-S3CRET")]
    [InlineData("tok€n-S3CRET")]
    [InlineData("to ken-S3CRET")]
    public void ATokenThatIsNotPrintableAsciiIsRefusedWithoutRepeatingIt(string token)
    {
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { BearerToken = token }));
        Assert.DoesNotContain("S3CRET", e.ToString(), StringComparison.Ordinal);
    }

    [Fact]
    public void ACredentialThatCannotBeEncodedIsRefusedWithoutRepeatingIt()
    {
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { Username = "demo", Password = "S3CRET\ud800" }));
        Assert.DoesNotContain("S3CRET", e.ToString(), StringComparison.Ordinal);
        var colon = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions { Username = "S3CRET:user", Password = "x" }));
        Assert.DoesNotContain("S3CRET", colon.ToString(), StringComparison.Ordinal);
    }
    [Theory]
    [InlineData(302)]
    [InlineData(500)]
    [InlineData(200)] // unreadable
    public async Task HeadersOfAnAnswerAreOnTheErrorAndNotInItsMessageOrText(int status)
    {
        var headers = new Dictionary<string, string> { ["Set-Cookie"] = "session=S3CRET-cookie; HttpOnly", ["Location"] = "https://elsewhere/?token=S3CRET-location" };
        using var stub = new StubServer(_ => new Reply(status, "<html>nope</html>"u8.ToArray(), "text/html", headers));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.DoesNotContain("S3CRET", e.Message, StringComparison.Ordinal);
        Assert.DoesNotContain("S3CRET", e.ToString(), StringComparison.Ordinal);
        Assert.Contains(e.Headers, h => h.Key == "Location" && h.Value.Any(v => v.Contains("S3CRET-location", StringComparison.Ordinal)));
        Assert.Contains(e.Headers, h => h.Key == "Set-Cookie");
    }
    [Fact]
    public async Task TheRawVariantsRaiseForEveryStatusOutside2xxToo()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"type":"X","message":"gone"}""", 404));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().GetTaskWithHttpInfoAsync("t"));
        Assert.Equal(404, e.Status);
        var redirect = new StubServer(_ => new Reply(302, Headers: new Dictionary<string, string> { ["Location"] = "/elsewhere" }));
        using var other = Helpers.Client(redirect);
        var r = await Assert.ThrowsAsync<OperatonApiException>(() => other.Api<ITaskApi>().GetTaskWithHttpInfoAsync("t"));
        Assert.Equal(302, r.Status);
        redirect.Dispose();
    }
    [Fact]
    public void ModelsThatCarryAPasswordDoNotShowItInTheirTextForm()
    {
        var properties = typeof(OperatonClient).Assembly.GetTypes()
            .Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Model" && t.IsClass)
            .SelectMany(t => t.GetProperties().Where(p => p.PropertyType == typeof(string) && p.CanWrite && p.Name.Contains("password", StringComparison.OrdinalIgnoreCase)))
            .ToList();
        Assert.Contains(properties, p => p.DeclaringType == typeof(UserCredentialsDto) && p.Name == "Password");
        Assert.Contains(properties, p => p.DeclaringType == typeof(UserCredentialsDto) && p.Name == "AuthenticatedUserPassword");
        Assert.Contains(properties, p => p.DeclaringType == typeof(BasicUserCredentialsDto));
        Assert.Contains(properties, p => p.DeclaringType == typeof(PasswordPolicyRequestDto));
        foreach (var property in properties)
        {
            var model = System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(property.DeclaringType!);
            property.SetValue(model, Secret);
            Assert.DoesNotContain(Secret, model.ToString()!, StringComparison.Ordinal);

            // the debugger shows ToString() for a class without a DebuggerDisplay: there is none that could show the property
            Assert.Empty(property.DeclaringType!.GetCustomAttributes(typeof(System.Diagnostics.DebuggerDisplayAttribute), inherit: true));

            // the body of a request carries it: that is what the model is for
            var json = (string)property.DeclaringType!.GetMethod("ToJson")!.Invoke(model, null)!;
            Assert.Contains(Secret, json, StringComparison.Ordinal);
        }
    }

    [Fact]
    public void ModelsThatHoldAModelWithAPasswordDoNotShowItEither()
    {
        var models = typeof(OperatonClient).Assembly.GetTypes().Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Model" && t.IsClass && !t.IsNested).ToList();
        var secretModels = models
            .Where(t => t.GetProperties().Any(p => p.PropertyType == typeof(string) && p.CanWrite && p.Name.Contains("password", StringComparison.OrdinalIgnoreCase)))
            .ToHashSet();

        static Type Element(Type type) => type.IsGenericType ? type.GetGenericArguments().Last() : type;

        var holders = models
            .SelectMany(t => t.GetProperties().Where(p => secretModels.Contains(Element(p.PropertyType))).Select(p => (Holder: t, Property: p)))
            .ToList();
        Assert.Contains(holders, h => h.Holder == typeof(UserDto) && h.Property.Name == "Credentials");
        foreach (var (holder, property) in holders)
        {
            var secretType = Element(property.PropertyType);
            var secret = System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(secretType);
            foreach (var password in secretType.GetProperties().Where(p => p.PropertyType == typeof(string) && p.Name.Contains("password", StringComparison.OrdinalIgnoreCase)))
            {
                password.SetValue(secret, Secret);
            }

            var model = System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(holder);
            object value = secret;
            if (property.PropertyType != secretType)
            {
                var list = (System.Collections.IList)Activator.CreateInstance(property.PropertyType)!;
                list.Add(secret);
                value = list;
            }

            property.SetValue(model, value);
            Assert.DoesNotContain(Secret, model.ToString()!, StringComparison.Ordinal);
            Assert.DoesNotContain(Secret, (string)holder.GetMethod("ToString", Type.EmptyTypes)!.Invoke(model, null)!, StringComparison.Ordinal);
        }
    }

    [Fact]
    public async Task APasswordIsStillSentInTheBodyOfARequest()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        await client.Api<IUserApi>().UpdateCredentialsAsync("jdoe", new UserCredentialsDto(Secret, "admin-pw"));
        Assert.Equal(Secret, (string?)Helpers.Json(stub.Requests.Single().BodyText)["password"]);
    }
    [Theory]
    [InlineData("model")]
    [InlineData("binary")]
    public async Task TheBodyOfAnErrorInLatin1IsNotDropped(string kind)
    {
        var body = Encoding.Latin1.GetBytes("Bad gateway: Störung ü é");
        using var stub = new StubServer(_ => new Reply(502, body, "text/plain; charset=iso-8859-1"));
        using var client = Helpers.Client(stub);
        Task call = kind == "model" ? client.Api<IVersionApi>().GetRestAPIVersionAsync() : client.Api<IProcessDefinitionApi>().GetProcessDefinitionDiagramAsync("x");
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => call);
        Assert.Equal(502, e.Status);
        Assert.Equal("Bad gateway: Störung ü é", e.Body);
        Assert.Contains("Störung", e.Message, StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("text/plain")]
    [InlineData("text/plain; charset=no-such-charset")]
    public async Task TheBodyOfAnErrorThatIsNotValidUtf8KeepsItsReadableTextWithReplacementCharacters(string contentType)
    {
        var body = new byte[] { (byte)'o', (byte)'k', (byte)' ', 0xe4, (byte)' ', (byte)'e', (byte)'n', (byte)'d' };
        using var stub = new StubServer(_ => new Reply(502, body, contentType));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal("ok \ufffd end", e.Body);
    }
}
