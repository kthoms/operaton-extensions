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
    public async Task AnEmptyAnswerOfADiagramIsAnEmptyStream()
    {
        using var stub = new StubServer(_ => new Reply(204));
        using var client = Helpers.Client(stub);
        var diagram = await client.Api<IProcessDefinitionApi>().GetProcessDefinitionDiagramByKeyAsync("k");
        Assert.Equal(0, diagram.Content.Length);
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
    public async Task ANamelessOrNullUploadIsRefusedBeforeASend()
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
        var renamed = new FileParameter("a.bpmn", new MemoryStream()) { Name = string.Empty };
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IDeploymentApi>().CreateDeploymentAsync(data: renamed));
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IProcessInstanceApi>().SetProcessInstanceVariableBinaryAsync("1", "v", renamed, "File"));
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
}
