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

using System.Net.Http.Headers;
using System.Text;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Client;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

public sealed class ScenarioFixture : IAsyncLifetime
{
    public string Key { get; } = Engine.Unique("sdk-it-order");

    public string Topic { get; } = Engine.Unique("ship");

    public string MessageKey { get; } = Engine.Unique("sdk-it-message");

    public string MessageName { get; } = Engine.Unique("payment");

    public List<string> DeploymentIds { get; } = new();

    public DeploymentWithDefinitionsDto Deployment { get; private set; } = null!;

    public string OrderXml => Engine.OrderProcess(Key, Topic);

    public async Task InitializeAsync()
    {
        // the document has one file per call: a request of our own deploys several files, so that the deployment gets a diagram
        Deployment = await Engine.DeployFiles(
            Engine.Unique("sdk-it"),
            (Key + ".bpmn", Encoding.UTF8.GetBytes(OrderXml)),
            (Key + ".png", Engine.Png),
            (MessageKey + ".bpmn", Encoding.UTF8.GetBytes(Engine.MessageProcess(MessageKey, MessageName))));
        DeploymentIds.Add(Deployment.Id);
    }

    public async Task DisposeAsync()
    {
        foreach (var id in DeploymentIds)
        {
            await Engine.Client.Api<IDeploymentApi>().DeleteDeploymentAsync(id, cascade: true);
        }
    }
}

[Collection(EngineCollection.Name)]
[Trait("Category", "Integration")]
public class ScenarioIntegrationTests : IClassFixture<ScenarioFixture>
{
    private readonly ScenarioFixture f;
    private readonly IDeploymentApi deployments = Engine.Client.Api<IDeploymentApi>();
    private readonly IProcessDefinitionApi definitions = Engine.Client.Api<IProcessDefinitionApi>();
    private readonly IProcessInstanceApi instances = Engine.Client.Api<IProcessInstanceApi>();
    private readonly ITaskApi tasks = Engine.Client.Api<ITaskApi>();
    private readonly IExternalTaskApi externalTasks = Engine.Client.Api<IExternalTaskApi>();
    private readonly IHistoricProcessInstanceApi history = Engine.Client.Api<IHistoricProcessInstanceApi>();
    private readonly IHistoricVariableInstanceApi historyVariables = Engine.Client.Api<IHistoricVariableInstanceApi>();

    public ScenarioIntegrationTests(ScenarioFixture fixture) => f = fixture;

    private static VariableValueDto V(object? value, string type) => new(value!, type);

    private async Task<string> StartOrder(Dictionary<string, VariableValueDto>? variables = null)
    {
        var started = await definitions.StartProcessInstanceByKeyAsync(f.Key, new StartProcessInstanceDto(businessKey: Engine.Unique("order"), variables: variables));
        return started.Id;
    }

    private async Task<TaskWithAttachmentAndCommentDto> OnlyTask(string processInstanceId)
    {
        var list = await tasks.GetTasksAsync(processInstanceId: processInstanceId);
        return Assert.Single(list);
    }

    private async Task<LockedExternalTaskDto> LockExternalTask(string processInstanceId, string workerId, List<string>? variables = null) =>
        await Engine.Until("the external task", async () =>
        {
            var locked = await externalTasks.FetchAndLockAsync(new FetchExternalTasksDto(workerId, 5, topics: new() { new FetchExternalTaskTopicDto(f.Topic, 60_000, variables) }));
            return locked.FirstOrDefault(t => t.ProcessInstanceId == processInstanceId);
        });

    [Fact]
    public async Task AnswersTheVersionOfTheImage() =>
        Assert.Equal(Engine.Version, (await Engine.Client.Api<IVersionApi>().GetRestAPIVersionAsync()).Version);

    [Fact]
    public async Task DeploysSeveralFilesAndReadsTheDeploymentTimeAsADate()
    {
        Assert.Equal(2, f.Deployment.DeployedProcessDefinitions.Count);
        Assert.InRange(Math.Abs((f.Deployment.DeploymentTime!.Value - DateTimeOffset.UtcNow).TotalMinutes), 0, 10);
        var resources = await deployments.GetDeploymentResourcesAsync(f.Deployment.Id);
        Assert.Equal(new[] { f.Key + ".bpmn", f.Key + ".png", f.MessageKey + ".bpmn" }.Order(), resources.Select(r => r.Name).Order());
    }

    [Theory]
    [InlineData("activation.bpmn")]
    [InlineData("Bestellung-äöü-€.bpmn")]
    public async Task DeploysAFileUnderItsOwnNameAndTheEngineReadsTheActivationTimeToTheMillisecond(string fileName)
    {
        // a time of its own for each run, so that the job can be told from the jobs of other runs
        var activation = new DateTimeOffset(2031, 6, 7, 8, 9, 10, 123, TimeSpan.Zero).AddMinutes(Random.Shared.Next(0, 1440 * 30));
        var created = await deployments.CreateDeploymentAsync(
            deploymentName: Engine.Unique("sdk-it-activation"),
            deploymentActivationTime: activation.ToOffset(TimeSpan.FromMinutes(330)),
            data: OperatonFile.FromText(fileName, Engine.OrderProcess(Engine.Unique("sdk-it-activation"), Engine.Unique("t")), "text/xml"));
        f.DeploymentIds.Add(created.Id);
        var resource = Assert.Single(await deployments.GetDeploymentResourcesAsync(created.Id));
        Assert.Equal(fileName, resource.Name);
        var definition = Assert.Single(await definitions.GetProcessDefinitionsAsync(deploymentId: created.Id));
        Assert.True(definition.Suspended); // it is activated at the given time
        var timers = await Engine.Client.Api<IJobApi>().GetJobsAsync(timers: true);
        Assert.Contains(timers, job => job.DueDate == activation);
    }

    [Fact]
    public async Task StartsWithTypedVariablesAndReadsThemBackWithTheirTypesAndValues()
    {
        var date = new DateTimeOffset(2030, 1, 23, 11, 42, 42, 123, TimeSpan.Zero);
        var id = await StartOrder(new()
        {
            ["text"] = V("hello äöü", "String"),
            ["count"] = V(42, "Integer"),
            ["big"] = V(1L << 40, "Long"),
            ["huge"] = V(long.MaxValue, "Long"),
            ["ratio"] = V(0.1, "Double"),
            ["exact1"] = V(907.3038322028689, "Double"),
            ["exact2"] = V(0.9046212365765801, "Double"),
            ["flag"] = V(true, "Boolean"),
            ["nothing"] = V(null, "Null"),
            ["json"] = V("{\"a\":[1,2,{\"b\":null}]}", "Json"),
            ["looksLikeDate"] = V("2030-01-23T13:42:42.000+0200", "String"),
            ["when"] = V(date, "Date"),
        });
        var v = await instances.GetProcessInstanceVariablesAsync(id, deserializeValues: false);
        Assert.Equal(("String", "hello äöü"), (v["text"].Type, v["text"].Value));
        Assert.Equal(("Integer", 42L), (v["count"].Type, v["count"].Value));
        Assert.Equal(("Long", 1L << 40), (v["big"].Type, v["big"].Value));
        Assert.Equal(("Long", long.MaxValue), (v["huge"].Type, v["huge"].Value));
        Assert.Equal(("Double", 0.1), (v["ratio"].Type, v["ratio"].Value));
        // doubles arrive exactly: the same bits, not the nearest shorter number
        Assert.Equal(("Double", 907.3038322028689), (v["exact1"].Type, v["exact1"].Value));
        Assert.Equal(("Double", 0.9046212365765801), (v["exact2"].Type, v["exact2"].Value));
        Assert.Equal(BitConverter.DoubleToInt64Bits(907.3038322028689), BitConverter.DoubleToInt64Bits(Assert.IsType<double>(v["exact1"].Value)));
        Assert.Equal(BitConverter.DoubleToInt64Bits(0.9046212365765801), BitConverter.DoubleToInt64Bits(Assert.IsType<double>(v["exact2"].Value)));
        Assert.Equal(("Boolean", true), (v["flag"].Type, v["flag"].Value));
        Assert.Equal("Null", v["nothing"].Type);
        Assert.Null(v["nothing"].Value);
        Assert.Equal(("Json", "{\"a\":[1,2,{\"b\":null}]}"), (v["json"].Type, v["json"].Value));
        Assert.Equal(("String", "2030-01-23T13:42:42.000+0200"), (v["looksLikeDate"].Type, v["looksLikeDate"].Value));
        Assert.Equal("Date", v["when"].Type);
        Assert.Equal(date, OperatonDates.Parse((string)v["when"].Value));
    }

    [Fact]
    public async Task SetsADueDateReadsItBackAndFindsTheTaskByItEqualToTheMillisecond()
    {
        var id = await StartOrder();
        var task = await OnlyTask(id);
        Assert.Equal("Review order", task.Name);
        Assert.InRange(Math.Abs((task.Created!.Value - DateTimeOffset.UtcNow).TotalMinutes), 0, 10);

        // microseconds are cut off, not rounded and not read as milliseconds
        var due = OperatonDates.Parse("2030-01-23T17:12:42.123456+05:30");
        Assert.Equal(new DateTimeOffset(2030, 1, 23, 11, 42, 42, 123, TimeSpan.Zero), due);
        var update = Engine.ToUpdate(task); // PUT /task/{id} replaces the whole task: start from the task that was read
        update.Due = due;
        await tasks.UpdateTaskAsync(task.Id, update);

        var back = await tasks.GetTaskAsync(task.Id);
        Assert.Equal(due, back.Due);
        Assert.Equal(task.Name, back.Name);

        var byFilter = await tasks.GetTasksAsync(processInstanceId: id, dueAfter: OperatonDates.Format(due.AddMilliseconds(-1)), dueBefore: OperatonDates.Format(due.AddMilliseconds(1)));
        Assert.Equal(new[] { task.Id }, byFilter.Select(t => t.Id));
        var byDate = await tasks.GetTasksAsync(processInstanceId: id, dueDate: OperatonDates.Format(due));
        Assert.Equal(new[] { task.Id }, byDate.Select(t => t.Id));
        var byBody = await tasks.QueryTasksAsync(taskQueryDto: new TaskQueryDto { ProcessInstanceId = id, DueDate = due });
        Assert.Equal(new[] { task.Id }, byBody.Select(t => t.Id));
        Assert.Empty(await tasks.GetTasksAsync(processInstanceId: id, dueAfter: OperatonDates.Format(due)));
        Assert.Equal(1, (await tasks.GetTasksCountAsync(processInstanceId: id, dueBefore: OperatonDates.Format(due.AddMilliseconds(1)))).Count);
    }

    [Fact]
    public async Task CompletesTheTaskLocksAndCompletesTheExternalTaskAndReadsTheHistory()
    {
        var id = await StartOrder(new() { ["orderNo"] = V("A-1", "String") });
        await tasks.CompleteAsync((await OnlyTask(id)).Id, new CompleteTaskDto(new() { ["approved"] = V(true, "Boolean") }));

        var workerId = Engine.Unique("worker");
        var locked = await LockExternalTask(id, workerId, new() { "orderNo" });
        Assert.InRange(Math.Abs((locked.LockExpirationTime!.Value - DateTimeOffset.UtcNow).TotalMinutes), 0, 10);
        Assert.Equal(("String", "A-1"), (locked.Variables["orderNo"].Type, locked.Variables["orderNo"].Value));
        await externalTasks.CompleteExternalTaskResourceAsync(locked.Id, new CompleteExternalTaskDto(workerId, new() { ["shipped"] = V(3, "Integer") }));

        var instance = Assert.Single(await history.GetHistoricProcessInstancesAsync(processInstanceId: id));
        Assert.Equal("COMPLETED", instance.State.ToString());
        Assert.NotNull(instance.StartTime);
        Assert.True(instance.EndTime >= instance.StartTime);
        var variables = (await historyVariables.GetHistoricVariableInstancesAsync(processInstanceId: id)).ToDictionary(x => x.Name);
        Assert.Equal(("String", "A-1"), (variables["orderNo"].Type, variables["orderNo"].Value));
        Assert.Equal(("Boolean", true), (variables["approved"].Type, variables["approved"].Value));
        Assert.Equal(("Integer", 3L), (variables["shipped"].Type, variables["shipped"].Value));

        var finished = await history.GetHistoricProcessInstancesAsync(processInstanceId: id, finishedAfter: instance.EndTime!.Value.AddMilliseconds(-1), finishedBefore: instance.EndTime.Value.AddMilliseconds(1));
        Assert.Equal(new[] { id }, finished.Select(i => i.Id));

        // the untyped value of the history query: a string, a number and a boolean
        Assert.Equal(id, Assert.Single(await historyVariables.GetHistoricVariableInstancesAsync(processInstanceId: id, variableName: "orderNo", variableValue: "A-1")).ProcessInstanceId);
        // GET treats the value as a String, a number and a boolean are matched by the POST body (typed JSON)
        foreach (var (name, value) in new (string, object)[] { ("shipped", 3), ("approved", true) })
        {
            var typed = await historyVariables.QueryHistoricVariableInstancesAsync(historicVariableInstanceQueryDto: new HistoricVariableInstanceQueryDto { ProcessInstanceId = id, VariableName = name, VariableValue = value });
            Assert.Equal(id, Assert.Single(typed).ProcessInstanceId);
        }

        var byBody = await historyVariables.QueryHistoricVariableInstancesAsync(historicVariableInstanceQueryDto: new HistoricVariableInstanceQueryDto { ProcessInstanceId = id, VariableName = "orderNo", VariableValue = "A-1" });
        Assert.Equal("A-1", Assert.Single(byBody).Value);
    }

    [Fact]
    public async Task ReportsAFailureOfAnExternalTaskAndReadsItsErrorDetailsAsText()
    {
        var id = await StartOrder();
        await tasks.CompleteAsync((await OnlyTask(id)).Id, new CompleteTaskDto());
        var workerId = Engine.Unique("worker");
        var locked = await LockExternalTask(id, workerId);
        const string details = "java.lang.IllegalStateException: no stock\n\tat org.example.Shop.ship(Shop.java:7)\nüñí";
        await externalTasks.HandleFailureAsync(locked.Id, new ExternalTaskFailureDto(workerId, "no stock", details, 0, 0));
        Assert.Equal(details, await externalTasks.GetExternalTaskErrorDetailsAsync(locked.Id));
        var task = Assert.Single(await externalTasks.GetExternalTasksAsync(processInstanceId: id));
        Assert.Equal("no stock", task.ErrorMessage);
        Assert.Equal(0, task.Retries);
    }

    [Fact]
    public async Task CorrelatesAMessage()
    {
        var started = await definitions.StartProcessInstanceByKeyAsync(f.MessageKey, new StartProcessInstanceDto());
        var result = await Engine.Client.Api<IMessageApi>().DeliverMessageAsync(new CorrelationMessageDto(f.MessageName, processInstanceId: started.Id, processVariables: new() { ["paid"] = V(99.5, "Double") }));
        _ = result; // 204 without a body when nothing is asked to be returned
        Assert.Equal("COMPLETED", Assert.Single(await history.GetHistoricProcessInstancesAsync(processInstanceId: started.Id)).State.ToString());
        var paid = (await historyVariables.GetHistoricVariableInstancesAsync(processInstanceId: started.Id)).Single(v => v.Name == "paid");
        Assert.Equal(("Double", 99.5), (paid.Type, paid.Value));
    }

    [Fact]
    public async Task ReturnsTheBpmnXmlAsDeployedAndTheResourceAndTheDiagramByteForByte()
    {
        Assert.Equal(f.OrderXml, (await definitions.GetProcessDefinitionBpmn20XmlByKeyAsync(f.Key)).Bpmn20Xml);

        var definition = Assert.Single(await definitions.GetProcessDefinitionsAsync(key: f.Key, deploymentId: f.Deployment.Id));
        var resources = await deployments.GetDeploymentResourcesAsync(f.Deployment.Id);
        var resource = await deployments.GetDeploymentResourceDataAsync(f.Deployment.Id, resources.Single(r => r.Name == f.Key + ".bpmn").Id);
        Assert.Equal(Encoding.UTF8.GetBytes(f.OrderXml), await Bytes(resource));

        Assert.Equal(Engine.Png, await Bytes((await definitions.GetProcessDefinitionDiagramAsync(definition.Id))!));
        Assert.Equal(Engine.Png, await Bytes((await definitions.GetProcessDefinitionDiagramByKeyAsync(f.Key))!));
    }

    private static async Task<byte[]> Bytes(FileParameter file)
    {
        using var memory = new MemoryStream();
        await file.Content.CopyToAsync(memory);
        return memory.ToArray();
    }

    [Fact]
    public async Task UploadsABinaryVariableAndReadsItBackByteForByte()
    {
        var id = await StartOrder();
        await instances.SetProcessInstanceVariableBinaryAsync(id, "attachment", OperatonFile.FromBytes("data.bin", Engine.Binary), "File");
        Assert.Equal(Engine.Binary, await Bytes(await instances.GetProcessInstanceVariableBinaryAsync(id, "attachment")));
        var variable = await instances.GetProcessInstanceVariableAsync(id, "attachment", deserializeValue: false);
        Assert.Equal("File", variable.Type);
        Assert.Equal("data.bin", variable.ValueInfo["filename"]);
        await Assert.ThrowsAsync<ArgumentException>(() => instances.SetProcessInstanceVariableBinaryAsync(id, "other", new MemoryStream(Engine.Binary)));
    }

    [Fact]
    public async Task ADownloadedFileWithACharsetInItsTypeCanBeUploadedAgainWithTheSameType()
    {
        // a File variable with an encoding is answered with a type that has a parameter ("text/plain; charset=UTF-8" on some engines, "application/octet-stream; charset=UTF-8" on others)
        var id = await StartOrder();
        var text = "Grüße ✓";
        await instances.SetProcessInstanceVariableAsync(id, "note", new VariableValueDto(Convert.ToBase64String(Encoding.UTF8.GetBytes(text)), "File", new Dictionary<string, object> { ["filename"] = "note.txt", ["mimetype"] = "text/plain", ["encoding"] = "UTF-8" }));
        var downloaded = await instances.GetProcessInstanceVariableBinaryAsync(id, "note");
        Assert.Contains("charset", downloaded.ContentType, StringComparison.OrdinalIgnoreCase);
        Assert.Equal("note.txt", downloaded.Name);
        await instances.SetProcessInstanceVariableBinaryAsync(id, "copy", downloaded, "File");
        var copy = await instances.GetProcessInstanceVariableBinaryAsync(id, "copy");
        Assert.Equal(text, Encoding.UTF8.GetString(await Bytes(copy)));
        Assert.NotEmpty(copy.ContentType); // the engine keeps the media type of the upload, the charset it keeps in the value info only on a File with an encoding
        var info = (await instances.GetProcessInstanceVariableAsync(id, "copy", deserializeValue: false)).ValueInfo;
        Assert.Equal("note.txt", info["filename"]);
    }

    [Fact]
    public async Task ReadsTheDeployedFormsAsText()
    {
        var key = Engine.Unique("sdk-it-form");
        const string html = "<form role=\"form\"><input name=\"amount\" type=\"text\"/> äöü</form>";
        var deployment = await Engine.DeployFiles(Engine.Unique("sdk-it-form"), (key + ".bpmn", Encoding.UTF8.GetBytes(Engine.FormProcess(key, "form.html"))), ("form.html", Encoding.UTF8.GetBytes(html)));
        f.DeploymentIds.Add(deployment.Id);
        Assert.Equal(html, await definitions.GetDeployedStartFormByKeyAsync(key));
        var started = await definitions.StartProcessInstanceByKeyAsync(key, new StartProcessInstanceDto());
        var task = Assert.Single(await tasks.GetTasksAsync(processInstanceId: started.Id));
        Assert.Equal(html, await tasks.GetDeployedFormAsync(task.Id));
    }

    [Fact]
    public async Task ReturnsTheCsvFormOfAReportThroughTheHttpClientOfTheCaller()
    {
        // the document lists text/csv as a second answer of the same operation, and the generated call reads JSON: ask with the Accept header
        using var http = new HttpClient();
        using var request = new HttpRequestMessage(HttpMethod.Get, Engine.Url + "/history/process-instance/report?reportType=duration&periodUnit=month");
        request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("text/csv"));
        using var response = await http.SendAsync(request);
        Assert.Contains("csv", response.Content.Headers.ContentType!.MediaType, StringComparison.Ordinal);
        Assert.Contains(',', (await response.Content.ReadAsStringAsync()).Split('\n')[0]);
    }

    [Fact]
    public async Task RaisesTheErrorFor404And400WithTheEnginesTypeAndMessage()
    {
        var missing = await Assert.ThrowsAsync<OperatonApiException>(() => instances.GetProcessInstanceAsync("does-not-exist"));
        Assert.Equal(404, missing.Status);
        Assert.False(string.IsNullOrEmpty(missing.EngineType));
        Assert.Contains("does-not-exist", missing.EngineMessage, StringComparison.Ordinal);
        Assert.Equal(missing.EngineType, Helpers.Json(missing.Body)["type"]!.ToString());

        // a date in a form the engine does not read: the string filters of GET /task take what the caller writes
        var invalid = await Assert.ThrowsAsync<OperatonApiException>(() => tasks.GetTasksAsync(dueAfter: "2030-01-23T13:42:42Z"));
        Assert.Equal(400, invalid.Status);
        Assert.Equal("InvalidRequestException", invalid.EngineType);
        Assert.Contains("dueAfter", invalid.EngineMessage, StringComparison.Ordinal);

        var parse = await Assert.ThrowsAsync<OperatonApiException>(() => deployments.CreateDeploymentAsync(data: OperatonFile.FromText("broken.bpmn", "<definitions>")));
        Assert.Equal(500, parse.Status); // the engine answers a model it cannot parse with 500, not 400
        Assert.Contains("broken.bpmn", parse.EngineMessage, StringComparison.Ordinal);
    }

    [Fact]
    public async Task ADotDotPathParameterCannotDeleteTheProcessInstance()
    {
        var id = await StartOrder(new() { ["x"] = V("1", "String") });
        var e = await Assert.ThrowsAsync<ArgumentException>(() => instances.DeleteProcessInstanceVariableAsync(id, ".."));
        Assert.Contains("dot segment", e.Message, StringComparison.Ordinal);
        Assert.Equal(id, (await instances.GetProcessInstanceAsync(id)).Id);
        await instances.DeleteProcessInstanceVariableAsync(id, "x");
        Assert.Equal(id, (await instances.GetProcessInstanceAsync(id)).Id);
    }

    [Fact]
    public async Task ThreeTextOperationsThatAnswer204AreNullNotAnErrorNorAnEmptyString()
    {
        // the document lists only 200 for them; every engine answers 204 for a job that has not failed and for a creation entry
        var key = Engine.Unique("sdk-it-timer");
        var deployment = await Engine.DeployFiles(Engine.Unique("sdk-it-timer"), (key + ".bpmn", Encoding.UTF8.GetBytes(Engine.TimerProcess(key))));
        f.DeploymentIds.Add(deployment.Id);
        var started = await definitions.StartProcessInstanceByKeyAsync(key, new StartProcessInstanceDto());
        var jobs = Engine.Client.Api<IJobApi>();
        var job = Assert.Single(await jobs.GetJobsAsync(processInstanceId: started.Id));
        Assert.Null(await jobs.GetStacktraceAsync(job.Id)); // GET /job/{id}/stacktrace

        var jobLogs = Engine.Client.Api<IHistoricJobLogApi>();
        var creation = (await jobLogs.GetHistoricJobLogsAsync(jobId: job.Id)).First(l => l.CreationLog == true);
        Assert.Null(await jobLogs.GetStacktraceHistoricJobLogAsync(creation.Id)); // GET /history/job-log/{id}/stacktrace

        var order = await StartOrder();
        await tasks.CompleteAsync((await OnlyTask(order)).Id, new CompleteTaskDto());
        var workerId = Engine.Unique("worker");
        await LockExternalTask(order, workerId);
        var taskLogs = Engine.Client.Api<IHistoricExternalTaskLogApi>();
        var created = (await taskLogs.GetHistoricExternalTaskLogsAsync(processInstanceId: order)).First(l => l.CreationLog == true);
        Assert.Null(await taskLogs.GetErrorDetailsHistoricExternalTaskLogAsync(created.Id)); // GET /history/external-task-log/{id}/error-details
    }

    [Theory]
    [InlineData("with space.txt")]
    [InlineData("Ümlaut äöü ß € 日本.txt")]
    [InlineData("it's.txt")]
    [InlineData("semi;colon,comma.txt")]
    [InlineData("100%.txt")]
    [InlineData("in  ner  spaces.txt")]
    [InlineData("back\\slash.txt")]
    [InlineData("a/b.txt")]
    [InlineData("a%22b.txt")]
    [InlineData("=?UTF-8?Q?a=20b?=")]
    [InlineData("=?UTF-8?B?YWJj?=")]
    [InlineData("=?x?=")]
    [InlineData("=?UTF-8?Q?a?b=20c?=.txt")]
    [InlineData("a=?UTF-8?Q?b?=.txt")]
    [InlineData("(=?UTF-8?Q?a=20b?=).txt")]
    [InlineData("=?UTF-8?Q?a b?=.txt")]
    [InlineData("=?no-such-charset?Q?a?=.txt")]
    [InlineData("=?IBM037?Q?a?=.txt")]
    [InlineData("=?IBM037?B?gQ==?=.txt")]
    [InlineData("=?UTF-32?B?AAAAYQ==?=.txt")]
    [InlineData("=?Cp1047?Q?a?=.txt")]
    [InlineData("=?x-MacRoman?Q?a=20b?=.txt")]
    [InlineData("=?CESU-8?Q?a?=.txt")]
    [InlineData("=?ISO8859_1?Q?a=E4?=.txt")]
    [InlineData("x =?UTF-8?Q?a?=.txt")]
    [InlineData("x =?IBM037?Q?a?=.txt")]
    [InlineData("\u00a0lead.txt")]
    [InlineData("trail.txt\u00a0")]
    [InlineData("\u3000lead.txt")]
    [InlineData("trail.txt\u3000")]
    [InlineData("=?UTF-8?Q?a\u00a0b?=.txt")]
    [InlineData("=?UTF-8?Q?a\u3000b?=.txt")]
    public async Task AnUploadedFileNameArrivesAtTheEngineUnchanged(string fileName)
    {
        var created = await deployments.CreateDeploymentAsync(
            deploymentName: Engine.Unique("sdk-it-name"),
            data: OperatonFile.FromText(fileName, "a plain text resource: no process definition is created, so no other test sees an odd resource name", "text/plain"));
        f.DeploymentIds.Add(created.Id);
        var resource = Assert.Single(await deployments.GetDeploymentResourcesAsync(created.Id));
        Assert.Equal(fileName, resource.Name);
    }

    [Theory]
    [InlineData("quo\"te.bpmn")]
    [InlineData("tab\there.bpmn")]
    [InlineData("line\nbreak.bpmn")]
    [InlineData("nul\0.bpmn")]
    [InlineData("bell\a.bpmn")]
    [InlineData("del\u007f.bpmn")]
    [InlineData("c1\u0085.bpmn")]
    public async Task AFileNameWithAControlCharacterOrAQuoteIsRefusedBeforeASend(string fileName)
    {
        var before = (await deployments.GetDeploymentsCountAsync()).Count;
        Assert.Throws<ArgumentException>(() => OperatonFile.FromText(fileName, "x"));
        Assert.Throws<ArgumentException>(() => new FileParameter(fileName, new MemoryStream()));
        Assert.Throws<ArgumentException>(() => new FileParameter(fileName, "text/xml", new MemoryStream()));
        Assert.Throws<ArgumentException>(() => new FileParameter("ok.bpmn", new MemoryStream()) { Name = fileName });
        Assert.Equal(before, (await deployments.GetDeploymentsCountAsync()).Count);
    }

    [Fact]
    public async Task DeletesTheDeploymentAndThenItIsGone()
    {
        var created = await deployments.CreateDeploymentAsync(data: OperatonFile.FromText("gone.bpmn", Engine.OrderProcess(Engine.Unique("sdk-it-gone"), Engine.Unique("t"))));
        await deployments.DeleteDeploymentAsync(created.Id, cascade: true);
        var error = await Assert.ThrowsAsync<OperatonApiException>(() => deployments.GetDeploymentAsync(created.Id));
        Assert.Equal(404, error.Status);
    }
}
