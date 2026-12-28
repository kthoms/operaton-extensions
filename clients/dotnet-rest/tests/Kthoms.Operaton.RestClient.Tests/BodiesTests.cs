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
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>Binary and text answers, uploads and timeouts.</summary>
public class BodiesTests
{
    private static byte[] AllBytes() => Enumerable.Range(0, 256).Select(i => (byte)i).Concat(new byte[] { 0x0d, 0x0a, 0xff, 0xfe, 0x00, 0xc3, 0x28 }).ToArray();

    [Fact]
    public async Task BinaryAnswersArriveByteForByte()
    {
        var bytes = AllBytes();
        using var stub = new StubServer(_ => new Reply(200, bytes, "application/octet-stream", new Dictionary<string, string> { ["Content-Disposition"] = "attachment; filename=\"data.bin\"" }));
        using var client = Helpers.Client(stub);
        var file = await client.Api<IDeploymentApi>().GetDeploymentResourceDataAsync("1", "2");
        using var memory = new MemoryStream();
        await file.Content.CopyToAsync(memory);
        Assert.Equal(bytes, memory.ToArray());
        Assert.Equal("data.bin", file.Name);
        var variable = await client.Api<IProcessInstanceApi>().GetProcessInstanceVariableBinaryAsync("1", "v");
        using var again = new MemoryStream();
        await variable.Content.CopyToAsync(again);
        Assert.Equal(bytes, again.ToArray());
    }

    [Fact]
    public async Task NoContentForADiagramIsNoResultAndAnEmptyBodyWith200IsAnEmptyFile()
    {
        using var stub = new StubServer(r => r.Path.Contains("/empty/", StringComparison.Ordinal) ? new Reply(200, Array.Empty<byte>(), "image/png") : new Reply(204));
        using var client = Helpers.Client(stub);
        var api = client.Api<IProcessDefinitionApi>();
        Assert.Null(await api.GetProcessDefinitionDiagramByKeyAsync("k"));
        var empty = await api.GetProcessDefinitionDiagramByKeyAsync("empty");
        Assert.NotNull(empty);
        Assert.Equal(0, empty.Content.Length);
    }

    [Fact]
    public async Task StackTracesAndFormsArriveAsText()
    {
        const string text = "java.lang.IllegalStateException: no stock\n\tat Shop.ship(Shop.java:7)\nüñí";
        using var stub = new StubServer(_ => Reply.Text(text));
        using var client = Helpers.Client(stub);
        Assert.Equal(text, await client.Api<IExternalTaskApi>().GetExternalTaskErrorDetailsAsync("1"));
        stub.Handler = _ => Reply.Text("<form><input name=\"ä\"/></form>", "application/xhtml+xml");
        Assert.Equal("<form><input name=\"ä\"/></form>", await client.Api<ITaskApi>().GetRenderedFormAsync("1"));
        Assert.Equal("<form><input name=\"ä\"/></form>", await client.Api<ITaskApi>().GetDeployedFormAsync("1"));
        Assert.Equal("<form><input name=\"ä\"/></form>", await client.Api<IProcessDefinitionApi>().GetRenderedStartFormByKeyAsync("k"));
        Assert.Equal("<form><input name=\"ä\"/></form>", await client.Api<IProcessDefinitionApi>().GetDeployedStartFormAsync("k"));
    }

    [Fact]
    public async Task AnUploadFromMemoryAndFromAFileKeepsItsName()
    {
        var path = Path.Combine(Path.GetTempPath(), "order-" + Guid.NewGuid().ToString("N") + ".bpmn");
        await File.WriteAllTextAsync(path, "<from-disk/>");
        try
        {
            using var stub = new StubServer();
            using var client = Helpers.Client(stub);
            var api = client.Api<IDeploymentApi>();
            await api.CreateDeploymentAsync(data: OperatonFile.FromBytes("memory.bpmn", AllBytes()));
            await api.CreateDeploymentAsync(data: OperatonFile.FromText("text-ä.bpmn", "<x/>"));
            await api.CreateDeploymentAsync(data: new FileParameter("stream.bpmn", new MemoryStream(new byte[] { 1, 2, 3 })));
            await api.CreateDeploymentAsync(data: OperatonFile.FromPath(path));
            await using (var stream = File.OpenRead(path))
            {
                await api.CreateDeploymentAsync(data: new FileParameter(stream));
            }

            var parts = stub.Requests.Select(r => Helpers.Parts(r).Single(p => p.Name == "data")).ToList();
            Assert.Equal(new[] { "memory.bpmn", "text-ä.bpmn", "stream.bpmn", Path.GetFileName(path), Path.GetFileName(path) }, parts.Select(p => p.FileName));
            Assert.Equal(AllBytes(), parts[0].Content);
            Assert.Equal("<x/>", parts[1].Text);
            Assert.Equal(new byte[] { 1, 2, 3 }, parts[2].Content);
            Assert.Equal("<from-disk/>", parts[3].Text);
        }
        finally
        {
            File.Delete(path);
        }
    }

    [Fact]
    public void ANamelessOrNullUploadIsRefusedBeforeASend()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        Assert.Throws<ArgumentException>(() => new FileParameter(new MemoryStream(new byte[] { 1 })));
        Assert.Throws<ArgumentException>(() => (FileParameter)new MemoryStream(new byte[] { 1 }));
        Assert.Throws<ArgumentException>(() => new FileParameter(string.Empty, new MemoryStream()));
        Assert.Throws<ArgumentException>(() => new FileParameter("  ", "text/plain", new MemoryStream()));
        Assert.Throws<ArgumentNullException>(() => new FileParameter("a.txt", null!));
        Assert.Throws<ArgumentNullException>(() => new FileParameter((Stream)null!));
        Assert.Throws<ArgumentNullException>(() => OperatonFile.FromBytes("a", null!));
        Assert.Throws<ArgumentException>(() => OperatonFile.FromBytes(string.Empty, new byte[1]));
        var renamed = OperatonFile.FromText("a.bpmn", "<x/>");
        Assert.Throws<ArgumentException>(() => renamed.Name = string.Empty); // the name is checked when it is set, a file never holds an unusable one
        Assert.Throws<ArgumentException>(() => renamed.ContentType = "not a type");
        Assert.Equal("a.bpmn", renamed.Name);
        Assert.Empty(stub.Requests);
    }

    [Fact]
    public async Task ABinaryVariableIsUploadedWithItsName()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        await client.Api<IProcessInstanceApi>().SetProcessInstanceVariableBinaryAsync("1", "attachment", OperatonFile.FromBytes("scan.pdf", AllBytes(), "application/pdf"), "File");
        var parts = Helpers.Parts(stub.Requests.Single());
        Assert.Equal("scan.pdf", parts.Single(p => p.Name == "data").FileName);
        Assert.Equal("File", parts.Single(p => p.Name == "valueType").Text);
    }

    [Fact]
    public async Task TheDefaultTimeoutIsThirtySecondsAndACallThatRunsOutRaisesATimeout()
    {
        Assert.Equal(TimeSpan.FromSeconds(30), OperatonRestApi.DefaultTimeout);
        using var stub = new StubServer(_ => Reply.Json("{}") with { Delay = TimeSpan.FromSeconds(5) });
        using var client = Helpers.Client(stub, o => o.Timeout = TimeSpan.FromMilliseconds(300));
        var e = await Assert.ThrowsAsync<TaskCanceledException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.IsType<TimeoutException>(e.InnerException);
    }

    [Fact]
    public async Task ATimeoutOfZeroMeansNoDeadline()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"v"}""") with { Delay = TimeSpan.FromMilliseconds(400) });
        using var client = Helpers.Client(stub, o => o.Timeout = TimeSpan.Zero);
        Assert.Equal("v", (await client.Api<IVersionApi>().GetRestAPIVersionAsync()).Version);
    }

    [Theory]
    [InlineData(-1000)]
    [InlineData(-5)]
    public void ANegativeTimeoutIsRefused(int milliseconds)
    {
        Assert.Throws<ArgumentOutOfRangeException>(() => new OperatonClient(new OperatonClientOptions { Timeout = TimeSpan.FromMilliseconds(milliseconds) }));
        Assert.Throws<ArgumentOutOfRangeException>(() => new Configuration().Timeout = TimeSpan.FromMilliseconds(milliseconds));
    }

    [Fact]
    public void ATimeoutThePlatformCannotRepresentIsRefused()
    {
        Assert.Throws<ArgumentOutOfRangeException>(() => new OperatonClient(new OperatonClientOptions { Timeout = TimeSpan.FromDays(100) }));
        Assert.Throws<ArgumentOutOfRangeException>(() => new Configuration().Timeout = TimeSpan.MaxValue);
        Assert.Throws<ArgumentOutOfRangeException>(() => new Configuration().Timeout = TimeSpan.FromMilliseconds((double)int.MaxValue + 1));
        using var longest = new OperatonClient(new OperatonClientOptions { Timeout = TimeSpan.FromMilliseconds(int.MaxValue) });
        using var infinite = new OperatonClient(new OperatonClientOptions { Timeout = System.Threading.Timeout.InfiniteTimeSpan });
        Assert.Equal(TimeSpan.Zero, infinite.Configuration.Timeout);
    }

    [Fact]
    public async Task AnHttpClientOfTheCallerIsUsedAndNotDisposed()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"v"}"""));
        using var http = new HttpClient();
        var client = new OperatonClient(new OperatonClientOptions { BaseUrl = stub.BaseUrl, HttpClient = http });
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        client.Dispose();
        using var response = await http.GetAsync(stub.BaseUrl + "/version");
        Assert.True(response.IsSuccessStatusCode);
        Assert.Equal(2, stub.Requests.Count);
    }

    [Fact]
    public void ABaseUrlWithATrailingSlashWorksAndANamedEngineIsKept()
    {
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = "https://engine.example.org/engine-rest/engine/default/" });
        Assert.Equal("https://engine.example.org/engine-rest/engine/default", client.Configuration.BasePath);
    }

    private sealed class OneWayStream(byte[] bytes) : Stream
    {
        private readonly MemoryStream inner = new(bytes);

        public override bool CanRead => true;

        public override bool CanSeek => false;

        public override bool CanWrite => false;

        public override long Length => throw new NotSupportedException();

        public override long Position
        {
            get => throw new NotSupportedException();
            set => throw new NotSupportedException();
        }

        public override void Flush()
        {
        }

        public override int Read(byte[] buffer, int offset, int count) => inner.Read(buffer, offset, count);

        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();

        public override void SetLength(long value) => throw new NotSupportedException();

        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    [Fact]
    public async Task AFileUsedTwiceSendsItsContentTwice()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        var api = client.Api<IDeploymentApi>();
        var memory = OperatonFile.FromText("a.bpmn", "<process/>");
        await api.CreateDeploymentAsync(data: memory);
        await api.CreateDeploymentAsync(data: memory);
        var fromStream = new FileParameter("b.bpmn", new MemoryStream("<b/>"u8.ToArray()));
        await api.CreateDeploymentAsync(data: fromStream);
        await api.CreateDeploymentAsync(data: fromStream);
        var oneWay = new FileParameter("c.bpmn", new OneWayStream("<c/>"u8.ToArray())); // a stream that cannot be rewound is read once, here
        await api.CreateDeploymentAsync(data: oneWay);
        await api.CreateDeploymentAsync(data: oneWay);
        var requests = stub.Requests;
        Assert.Equal(6, requests.Count);
        Assert.Equal(new[] { "<process/>", "<process/>", "<b/>", "<b/>", "<c/>", "<c/>" }, requests.Select(r => Helpers.Parts(r).Single(p => p.FileName is not null).Text));
    }

    [Fact]
    public async Task OneFileSentInParallelArrivesCompleteEveryTime()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        var api = client.Api<IDeploymentApi>();
        var text = new string('x', 200_000);
        var file = OperatonFile.FromText("big.bpmn", text);
        await Task.WhenAll(Enumerable.Range(0, 40).Select(_ => Task.Run(() => api.CreateDeploymentAsync(data: file))));
        Assert.Equal(40, stub.Requests.Count);
        Assert.All(stub.Requests, r => Assert.Equal(text, Helpers.Parts(r).Single(p => p.FileName is not null).Text));
    }

    [Fact]
    public async Task ASeekableStreamIsReadFromWhereItStoodAndTheFileKeepsThose()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        var api = client.Api<IDeploymentApi>();
        var stream = new MemoryStream("XX<d/>"u8.ToArray()) { Position = 2 };
        var file = new FileParameter("d.bpmn", stream);
        await api.CreateDeploymentAsync(data: file);
        stream.Position = 0; // whatever happens to the stream afterwards does not change the file
        stream.SetLength(0);
        await api.CreateDeploymentAsync(data: file);
        Assert.All(stub.Requests, r => Assert.Equal("<d/>", Helpers.Parts(r).Single(p => p.FileName is not null).Text));
    }

    [Fact]
    public void ASecondFileOverTheSameStreamOrOverAStreamAtItsEndIsRefusedNotEmpty()
    {
        var stream = new MemoryStream("<e/>"u8.ToArray());
        _ = new FileParameter("e.bpmn", stream);
        Assert.Throws<ArgumentException>(() => new FileParameter("f.bpmn", stream));
        var oneWay = new OneWayStream("<g/>"u8.ToArray());
        _ = new FileParameter("g.bpmn", oneWay);
        Assert.Throws<ArgumentException>(() => new FileParameter("h.bpmn", oneWay));
        var read = new MemoryStream("<i/>"u8.ToArray());
        read.ReadExactly(new byte[4]);
        Assert.Throws<ArgumentException>(() => new FileParameter("i.bpmn", read));
        Assert.Empty(new FileParameter("empty.bpmn", new MemoryStream()).Content.ReadAllBytes()); // an empty file is a file
    }

    [Fact]
    public void TheContentOfAFileCannotBeReplacedAndEveryReadStartsAtTheBeginning()
    {
        var file = OperatonFile.FromText("a.txt", "abc");
        Assert.Null(typeof(FileParameter).GetProperty(nameof(FileParameter.Content))!.SetMethod);
        Assert.Equal("abc", new StreamReader(file.Content).ReadToEnd());
        Assert.Equal("abc", new StreamReader(file.Content).ReadToEnd());
        var bytes = new byte[] { 1, 2, 3 };
        var fromBytes = OperatonFile.FromBytes("b.bin", bytes);
        bytes[0] = 9; // the file owns its bytes
        Assert.Equal(new byte[] { 1, 2, 3 }, fromBytes.Content.ReadAllBytes());
    }

    [Theory]
    [InlineData("text/plain; charset=UTF-8")]
    [InlineData("application/xml; charset=utf-8")]
    [InlineData("multipart/form-data; boundary=x")]
    public async Task ADownloadedFileWithATypeThatHasParametersCanBeUploadedWithTheSameType(string type)
    {
        using var stub = new StubServer(r => r.Method == "GET"
            ? new Reply(200, "hello"u8.ToArray(), type, new Dictionary<string, string> { ["Content-Disposition"] = "attachment; filename=\"a.txt\"" })
            : new Reply(204));
        using var client = Helpers.Client(stub);
        var api = client.Api<IProcessInstanceApi>();
        var downloaded = (await api.GetProcessInstanceVariableBinaryWithHttpInfoAsync("1", "v")).Data;
        Assert.Equal(type, downloaded.ContentType, ignoreCase: true);
        await api.SetProcessInstanceVariableBinaryAsync("1", "v", downloaded, "File");
        var part = Helpers.Parts(stub.Requests.Last()).Single(p => p.FileName is not null);
        Assert.Equal("hello", part.Text);
        Assert.Equal(type, part.ContentType, ignoreCase: true);
        Assert.Null((await api.GetProcessInstanceVariableBinaryWithHttpInfoAsync("1", "v")).RawContent); // a download is not also kept as a text
    }

    [Theory]
    [InlineData("")]
    [InlineData("not a type")]
    [InlineData("text/plain, text/xml")]
    [InlineData("text")]
    public void AContentTypeThatCannotBeSentIsRefusedWhenTheFileIsCreated(string type)
    {
        Assert.Throws<ArgumentException>(() => OperatonFile.FromText("a.txt", "x", type));
        Assert.Throws<ArgumentException>(() => new FileParameter("a.txt", type, new MemoryStream()));
        Assert.Throws<ArgumentNullException>(() => OperatonFile.FromText("a.txt", "x", null!));
    }

    [Theory]
    [InlineData(" lead.txt")]
    [InlineData("trail.txt ")]
    [InlineData(" ü.txt")]
    [InlineData("end\\")]
    public void AFileNameTheEngineWouldStoreUnderAnotherNameIsRefusedByTheName(string name)
    {
        var e = Assert.Throws<ArgumentException>(() => OperatonFile.FromText(name, "x"));
        Assert.DoesNotContain("x", e.Message.Replace("text", string.Empty, StringComparison.Ordinal), StringComparison.Ordinal);
        Assert.Throws<ArgumentException>(() => new FileParameter(name, new MemoryStream()));
        Assert.Throws<ArgumentException>(() => new FileParameter(name, "text/plain", new MemoryStream()));
        Assert.Throws<ArgumentException>(() => new FileParameter("ok.txt", new MemoryStream()) { Name = name });
    }

    [Fact]
    public void AFileNameWithALoneSurrogateIsRefused()
    {
        var name = "lone" + '\ud800' + "surrogate.txt"; // built at run time: the test framework would replace it in a data row
        Assert.Throws<ArgumentException>(() => OperatonFile.FromText(name, "x"));
        Assert.Throws<ArgumentException>(() => new FileParameter(name, new MemoryStream()));
    }

    [Theory]
    [InlineData("in ner.txt")]
    [InlineData("a\\b.txt")]
    [InlineData("a/b.txt")]
    [InlineData("a;b.txt")]
    [InlineData("a%22b.txt")]
    [InlineData("it''s.txt")]
    public void NamesWithInnerSpacesBackslashesSlashesAndSemicolonsAreAccepted(string name) =>
        Assert.Equal(name, OperatonFile.FromText(name, "x").Name);

    [Fact]
    public void TheDueDateOfRetriesIsLeftOutWhenNullAndSentAsNullOnRequest()
    {
        // the engine keeps the due dates of the jobs when the property is absent and clears them when it is null: both can be sent
        foreach (var model in new object[] { new JobRetriesDto(retries: 3), new SetJobRetriesDto(retries: 3), new SetJobRetriesByProcessDto(retries: 3) })
        {
            var type = model.GetType();
            string Json() => (string)type.GetMethod("ToJson")!.Invoke(model, null)!;
            Assert.False(Helpers.Json(Json()).ContainsKey("dueDate"), type.Name);
            type.GetProperty("ClearDueDate")!.SetValue(model, true);
            var cleared = Helpers.Json(Json());
            Assert.True(cleared.ContainsKey("dueDate"), type.Name);
            Assert.Equal(Newtonsoft.Json.Linq.JTokenType.Null, cleared["dueDate"]!.Type);
            Assert.Equal(3, (int)cleared["retries"]!);
            type.GetProperty("DueDate")!.SetValue(model, new DateTimeOffset(2030, 1, 23, 13, 42, 42, TimeSpan.FromHours(2)));
            Assert.Equal("2030-01-23T13:42:42.000+0200", (string?)Helpers.Json(Json())["dueDate"]);
            type.GetProperty("ClearDueDate")!.SetValue(model, false);
            Assert.Equal("2030-01-23T13:42:42.000+0200", (string?)Helpers.Json(Json())["dueDate"]);
        }
    }

    [Fact]
    public async Task TheDueDateOfRetriesGoesOutAsNullOnTheWire()
    {
        using var stub = new StubServer(_ => new Reply(204));
        using var client = Helpers.Client(stub);
        await client.Api<IJobApi>().SetJobRetriesAsync("j", new JobRetriesDto(retries: 2));
        await client.Api<IJobApi>().SetJobRetriesAsync("j", new JobRetriesDto(retries: 2) { ClearDueDate = true });
        Assert.DoesNotContain("dueDate", stub.Requests[0].BodyText, StringComparison.Ordinal);
        Assert.Contains("\"dueDate\":null", stub.Requests[1].BodyText.Replace(" ", string.Empty, StringComparison.Ordinal), StringComparison.Ordinal);
    }

    [Fact]
    public async Task ASystemTextJsonValueIsSentAsItsJson()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        var values = new Dictionary<string, VariableValueDto>
        {
            ["string"] = new(System.Text.Json.JsonDocument.Parse("\"abc\"").RootElement, "String"),
            ["number"] = new(System.Text.Json.JsonDocument.Parse("42").RootElement, "Long"),
            ["object"] = new(System.Text.Json.JsonDocument.Parse("""{"a":[1,true,null]}""").RootElement, "Json"),
            ["node"] = new(System.Text.Json.Nodes.JsonNode.Parse("""{"b":2}"""), "Json"),
            ["document"] = new(System.Text.Json.JsonDocument.Parse("false"), "Boolean"),
        };
        await client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k", new StartProcessInstanceDto(variables: values));
        var sent = Helpers.Json(stub.Requests.Single().BodyText)["variables"]!;
        Assert.Equal("abc", (string?)sent["string"]!["value"]);
        Assert.Equal(42, (int)sent["number"]!["value"]!);
        Assert.Equal("""{"a":[1,true,null]}""", sent["object"]!["value"]!.ToString(Newtonsoft.Json.Formatting.None));
        Assert.Equal("""{"b":2}""", sent["node"]!["value"]!.ToString(Newtonsoft.Json.Formatting.None));
        Assert.False((bool)sent["document"]!["value"]!);

        stub.Handler = _ => throw new InvalidOperationException("nothing may be sent");
        var before = stub.Requests.Count;
        await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k",
            new StartProcessInstanceDto(variables: new() { ["x"] = new VariableValueDto(default(System.Text.Json.JsonElement), "String") })));
        Assert.Equal(before, stub.Requests.Count);
    }
}
