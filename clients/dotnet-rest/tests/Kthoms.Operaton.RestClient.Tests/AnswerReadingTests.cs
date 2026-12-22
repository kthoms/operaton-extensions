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
using System.IO.Compression;
using System.Text;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;
using Kthoms.Operaton.RestClient.Model;
using Newtonsoft.Json;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>How an answer is read: bodies that end early, empty files, text after the JSON, names of downloads, charsets, enums, cancellation.</summary>
public class AnswerReadingTests
{
    private static OperatonClient ClientOf(string baseUrl, Action<OperatonClientOptions>? configure = null)
    {
        var options = new OperatonClientOptions { BaseUrl = baseUrl, Timeout = TimeSpan.FromSeconds(10) };
        configure?.Invoke(options);
        return new OperatonClient(options);
    }

    private static Task Call(OperatonClient client, string kind) => kind switch
    {
        "model" => client.Api<IVersionApi>().GetRestAPIVersionAsync(),
        "list" => client.Api<ITaskApi>().GetTasksAsync(),
        "file" => client.Api<IDeploymentApi>().GetDeploymentResourceDataAsync("d", "r"),
        "text" => client.Api<IJobApi>().GetStacktraceAsync("j"),
        "void" => client.Api<IDeploymentApi>().DeleteDeploymentAsync("d"),
        _ => throw new ArgumentOutOfRangeException(nameof(kind)),
    };

    [Theory]
    [InlineData("model")]
    [InlineData("list")]
    [InlineData("file")]
    [InlineData("text")]
    [InlineData("void")]
    public async Task A2xxAnswerThatEndsEarlyIsAnErrorWithTheStatusForEveryKindOfResult(string kind)
    {
        using var server = new CallerClientTests.CutShortServer("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: 500", "PARTIAL");
        using var client = ClientOf(server.BaseUrl);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => Call(client, kind));
        Assert.Equal(200, e.Status);
        Assert.NotNull(e.InnerException);
        Assert.Contains("PARTIAL", e.Body, StringComparison.Ordinal);
    }

    [Fact]
    public async Task ADownloadOfZeroBytesIsAnEmptyFileWithItsNameAndType()
    {
        using var stub = new StubServer(_ => new Reply(200, Array.Empty<byte>(), "application/octet-stream", new Dictionary<string, string> { ["Content-Disposition"] = "attachment; filename=\"empty file.bpmn\"" }));
        using var client = Helpers.Client(stub);
        var file = await client.Api<IDeploymentApi>().GetDeploymentResourceDataAsync("d", "r");
        Assert.NotNull(file);
        Assert.Equal("empty file.bpmn", file.Name);
        Assert.Equal("application/octet-stream", file.ContentType);
        Assert.Empty(ReadAll(file));
    }

    private static byte[] ReadAll(FileParameter file)
    {
        using var memory = new MemoryStream();
        file.Content.CopyTo(memory);
        return memory.ToArray();
    }

    [Theory]
    [InlineData("attachment; filename=\"my file.bpmn\"", "my file.bpmn")]
    [InlineData("attachment; filename=plain.bpmn", "plain.bpmn")]
    [InlineData("attachment; filename*=UTF-8''Gr%C3%BC%C3%9Fe%20und%20mehr.bpmn", "Grüße und mehr.bpmn")]
    [InlineData("attachment; filename=\"Gruesse.bpmn\"; filename*=UTF-8''Gr%C3%BC%C3%9Fe.bpmn", "Grüße.bpmn")]
    [InlineData("attachment; filename=\"../up/evil.bpmn\"", "evil.bpmn")]
    [InlineData("attachment; filename=\"dir/\"", "")]
    [InlineData("attachment; filename=\"\"", "")]
    [InlineData("attachment", "")]
    [InlineData(null, "")]
    [InlineData("attachment; filename=\"unterminated", "")]
    [InlineData("§§ not a header at all ;;;", "")]
    public async Task TheNameOfADownloadIsTheOneTheEngineGaveAndAnUnusableNameNeverCostsTheAnswer(string? disposition, string expectedName)
    {
        var body = new byte[] { 1, 2, 3, 0xff };
        var headers = disposition is null ? null : new Dictionary<string, string> { ["Content-Disposition"] = disposition };
        using var stub = new StubServer(_ => new Reply(200, body, "application/octet-stream", headers));
        using var client = Helpers.Client(stub);
        var file = await client.Api<IDeploymentApi>().GetDeploymentResourceDataAsync("d", "r");
        Assert.Equal(body, ReadAll(file));
        if (expectedName.Length > 0 || disposition is null || !disposition.Contains("unterminated", StringComparison.Ordinal))
        {
            Assert.Equal(expectedName, file.Name);
        }
        else
        {
            // what the header parser of the platform makes of a broken header is its own; the answer is complete and the name has no folder
            Assert.DoesNotContain('/', file.Name);
        }
    }

    [Theory]
    [InlineData("[]<html>login</html>")]
    [InlineData("[] []")]
    [InlineData("[]x")]
    public async Task TextAfterTheJsonOfAListMakesTheAnswerUnreadable(string body)
    {
        using var stub = new StubServer(_ => Reply.Json(body));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<ITaskApi>().GetTasksAsync());
        Assert.Equal(200, e.Status);
        Assert.Equal(body, e.Body);
    }

    [Fact]
    public async Task TextAfterTheJsonOfAModelMakesTheAnswerUnreadable()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}<html>"""));
        using var client = Helpers.Client(stub);
        await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
    }

    [Theory]
    [InlineData("hex")]
    [InlineData("utf-7")]
    [InlineData("x-unknown")]
    [InlineData("\"\"")]
    public async Task AnUnusableCharsetNeverCostsTheStatusOfAnError(string charset)
    {
        using var stub = new StubServer(_ => new Reply(502, "bad gateway"u8.ToArray(), "text/plain; charset=" + charset));
        using var client = Helpers.Client(stub);
        foreach (var kind in new[] { "model", "list", "file", "text", "void" })
        {
            var e = await Assert.ThrowsAsync<OperatonApiException>(() => Call(client, kind));
            Assert.Equal(502, e.Status);
            Assert.Equal("bad gateway", e.Body);
        }
    }

    [Theory]
    [InlineData("hex")]
    [InlineData("utf-7")]
    public async Task AnUnusableCharsetOfASuccessIsAnErrorWithTheStatusNotAResult(string charset)
    {
        using var stub = new StubServer(_ => new Reply(200, "text"u8.ToArray(), "text/plain; charset=" + charset));
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IJobApi>().GetStacktraceAsync("j"));
        Assert.Equal(200, e.Status);
    }

    [Theory]
    [InlineData("gzip", System.Net.DecompressionMethods.GZip)]
    [InlineData("deflate", System.Net.DecompressionMethods.Deflate)]
    [InlineData("br", System.Net.DecompressionMethods.Brotli)]
    public async Task AnAnswerThatCannotBeDecompressedKeepsItsStatus(string encoding, System.Net.DecompressionMethods method)
    {
        using var stub = new StubServer(_ => new Reply(502, "this is not compressed data at all"u8.ToArray(), "text/plain", new Dictionary<string, string> { ["Content-Encoding"] = encoding }));
        using var client = ClientOf(stub.BaseUrl, o => o.ConfigureHandler = h => h.AutomaticDecompression = method);
        var e = await Assert.ThrowsAsync<OperatonApiException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(502, e.Status);
        Assert.NotNull(e.InnerException);
    }

    [Fact]
    public async Task AGzipAnswerIsReadWhenTheCallerSwitchedDecompressionOn()
    {
        using var compressed = new MemoryStream();
        using (var gzip = new GZipStream(compressed, CompressionLevel.Optimal, leaveOpen: true))
        {
            gzip.Write("""{"version":"zipped"}"""u8);
        }

        using var stub = new StubServer(_ => new Reply(200, compressed.ToArray(), "application/json", new Dictionary<string, string> { ["Content-Encoding"] = "gzip" }));
        using var client = ClientOf(stub.BaseUrl, o => o.ConfigureHandler = h => h.AutomaticDecompression = System.Net.DecompressionMethods.GZip);
        Assert.Equal("zipped", (await client.Api<IVersionApi>().GetRestAPIVersionAsync()).Version);
    }

    [Fact]
    public async Task AWebPageAsTheResultOfAFileOrTextOperationIsToldApartByItsContentTypeOnTheRawVariant()
    {
        // the engine answers these operations with a file or a text, so a login page of a proxy has the same shape as a result: the answer's Content-Type
        // is on the raw variant (a deployed resource may be an HTML file itself, which is why it is not refused)
        using var stub = new StubServer(_ => Reply.Text("<html>please log in</html>", "text/html"));
        using var client = Helpers.Client(stub);
        var file = await client.Api<IProcessDefinitionApi>().GetProcessDefinitionDiagramWithHttpInfoAsync("x");
        Assert.Contains("text/html", Assert.Single(file.Headers["Content-Type"]), StringComparison.Ordinal);
        var text = await client.Api<IJobApi>().GetStacktraceWithHttpInfoAsync("j");
        Assert.Contains("text/html", Assert.Single(text.Headers["Content-Type"]), StringComparison.Ordinal);
        Assert.Equal("<html>please log in</html>", text.Data);
    }

    [Fact]
    public async Task CancellingWhileTheBodyIsReadEndsTheCallWithTheCancelSignal()
    {
        using var server = new CallerClientTests.CutShortServer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500", "{\"version\":\"", TimeSpan.FromSeconds(30));
        using var client = ClientOf(server.BaseUrl, o => o.Timeout = TimeSpan.Zero);
        using var cancel = new CancellationTokenSource(TimeSpan.FromMilliseconds(400));
        var started = DateTime.UtcNow;
        var e = await Assert.ThrowsAnyAsync<OperationCanceledException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync(cancel.Token));
        Assert.IsNotType<OperatonApiException>(e);
        Assert.True(DateTime.UtcNow - started < TimeSpan.FromSeconds(10));
    }

    [Fact]
    public async Task ACancelledCallCarriesTheTokenOfTheCallerInEveryPhase()
    {
        // while the body is read
        using (var server = new CallerClientTests.CutShortServer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500", "{\"version\":\"", TimeSpan.FromSeconds(30)))
        {
            using var client = ClientOf(server.BaseUrl, o => o.Timeout = TimeSpan.FromSeconds(20));
            using var cancel = new CancellationTokenSource(TimeSpan.FromMilliseconds(300));
            var e = await Assert.ThrowsAnyAsync<OperationCanceledException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync(cancel.Token));
            Assert.Equal(cancel.Token, e.CancellationToken);
        }

        // while the answer is awaited
        using (var slow = new StubServer(_ => new Reply(200, "{}"u8.ToArray(), "application/json", Delay: TimeSpan.FromSeconds(20))))
        {
            using var client = Helpers.Client(slow, o => o.Timeout = TimeSpan.FromSeconds(30));
            using var cancel = new CancellationTokenSource(TimeSpan.FromMilliseconds(300));
            var e = await Assert.ThrowsAnyAsync<OperationCanceledException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync(cancel.Token));
            Assert.Equal(cancel.Token, e.CancellationToken);
        }

        // before it starts
        using var stub = new StubServer();
        using var third = Helpers.Client(stub);
        using var already = new CancellationTokenSource();
        await already.CancelAsync();
        var before = await Assert.ThrowsAnyAsync<OperationCanceledException>(() => third.Api<IVersionApi>().GetRestAPIVersionAsync(already.Token));
        Assert.Equal(already.Token, before.CancellationToken);
    }

    [Fact]
    public async Task ATimeoutWhileTheBodyIsReadNamesThePathAndNoQuery()
    {
        using var server = new CallerClientTests.CutShortServer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500", "[", TimeSpan.FromSeconds(30));
        using var client = ClientOf(server.BaseUrl, o => o.Timeout = TimeSpan.FromMilliseconds(400));
        var e = await Assert.ThrowsAnyAsync<TaskCanceledException>(() => client.Api<ITaskApi>().GetTasksAsync(taskId: "S3CRET-filter"));
        Assert.IsType<TimeoutException>(e.InnerException);
        Assert.Contains("/engine-rest/task", e.Message, StringComparison.Ordinal);
        Assert.DoesNotContain("S3CRET", Helpers.Everything(e), StringComparison.Ordinal);
    }

    [Fact]
    public void AnEnumPropertyOfAnAnswerIsNullableSoThatAnUnknownValueIsNull()
    {
        // every model an operation returns, directly or inside another one, and every enum property of them
        var models = typeof(OperatonClient).Assembly.GetTypes().Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Model" && t.IsClass && !t.IsNested).ToHashSet();
        var reachable = new HashSet<Type>();
        var queue = new Queue<Type>();

        void Add(Type type)
        {
            if (type.IsGenericType)
            {
                foreach (var argument in type.GetGenericArguments())
                {
                    Add(argument);
                }
            }

            if (models.Contains(type) && reachable.Add(type))
            {
                queue.Enqueue(type);
            }
        }

        foreach (var api in typeof(OperatonClient).Assembly.GetTypes().Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Api" && t is { IsClass: true, IsNested: false }))
        {
            foreach (var method in api.GetMethods().Where(m => m.ReturnType.IsGenericType))
            {
                // Task<T>, Task<ApiResponse<T>>, Task<List<T>>: every type in them
                Add(method.ReturnType);
            }
        }

        while (queue.Count > 0)
        {
            foreach (var property in queue.Dequeue().GetProperties())
            {
                Add(property.PropertyType);
            }
        }

        Assert.True(reachable.Count > 50, "reachable " + reachable.Count);
        var enums = reachable.SelectMany(m => m.GetProperties().Where(p => (Nullable.GetUnderlyingType(p.PropertyType) ?? p.PropertyType).IsEnum).Select(p => (Model: m, Property: p))).ToList();
        Assert.True(enums.Count >= 3, "enums " + enums.Count);
        Assert.All(enums, e => Assert.True(Nullable.GetUnderlyingType(e.Property.PropertyType) is not null, e.Model.Name + "." + e.Property.Name + " is a required enum in an answer"));

        // the ones that are required are of request models only
        var required = models.SelectMany(m => m.GetProperties().Where(p => p.PropertyType.IsEnum).Select(p => m)).ToHashSet();
        Assert.All(required, m => Assert.DoesNotContain(m, reachable));
        Assert.NotEmpty(required);
    }

    [Fact]
    public void AnUnknownEnumValueIsNullWhereNullCanBeAndAnErrorWhereItCannot()
    {
        var settings = OperatonJson.CreateSettings();
        var holder = typeof(OperatonClient).Assembly.GetTypes()
            .Where(t => t.Namespace == "Kthoms.Operaton.RestClient.Model" && t.IsClass && !t.IsNested)
            .SelectMany(t => t.GetProperties().Where(p => Nullable.GetUnderlyingType(p.PropertyType)?.IsEnum == true).Select(p => (Type: t, Property: p)))
            .First();
        var name = holder.Property.GetCustomAttributes(typeof(System.Runtime.Serialization.DataMemberAttribute), false)
            .Cast<System.Runtime.Serialization.DataMemberAttribute>().Single().Name!;
        var known = JsonConvert.DeserializeObject("{\"" + name + "\":\"" + EnumValue(Nullable.GetUnderlyingType(holder.Property.PropertyType)!) + "\"}", holder.Type, settings)!;
        Assert.NotNull(holder.Property.GetValue(known));
        var unknown = JsonConvert.DeserializeObject("{\"" + name + "\":\"a-value-of-a-newer-engine\"}", holder.Type, settings)!;
        Assert.Null(holder.Property.GetValue(unknown));

        // a required enum (of a request model) never becomes its first member or a number without a name
        var e = Assert.Throws<JsonSerializationException>(() =>
            JsonConvert.DeserializeObject<ProcessInstanceModificationInstructionDto>("""{"type":"a-value-of-a-newer-engine"}""", settings));
        Assert.Contains("a-value-of-a-newer-engine", e.Message, StringComparison.Ordinal);
    }

    private static string EnumValue(Type type)
    {
        var field = type.GetFields(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static).First();
        return field.GetCustomAttributes(typeof(System.Runtime.Serialization.EnumMemberAttribute), false)
            .Cast<System.Runtime.Serialization.EnumMemberAttribute>().Single().Value!;
    }
}
