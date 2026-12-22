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

using System.Reflection;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

public sealed class SweepFixture : IAsyncLifetime
{
    private string? deploymentId;

    public async Task InitializeAsync()
    {
        var key = Engine.Unique("sdk-sweep");
        var topic = Engine.Unique("sweep");
        var deployment = await Engine.DeployFiles(
            Engine.Unique("sdk-sweep"),
            (key + ".bpmn", System.Text.Encoding.UTF8.GetBytes(Engine.OrderProcess(key, topic))),
            (key + ".png", Engine.Png));
        deploymentId = deployment.Id;
        var definitions = Engine.Client.Api<IProcessDefinitionApi>();
        var tasks = Engine.Client.Api<ITaskApi>();
        // a running instance at a user task, a finished one, and one with a failed external task (an incident)
        await definitions.StartProcessInstanceByKeyAsync(key, new StartProcessInstanceDto(businessKey: "sweep-1", variables: new() { ["v"] = new VariableValueDto("x", "String") }));
        var second = await definitions.StartProcessInstanceByKeyAsync(key, new StartProcessInstanceDto(businessKey: "sweep-2"));
        var task = Assert.Single(await tasks.GetTasksAsync(processInstanceId: second.Id));
        await tasks.CompleteAsync(task.Id, new CompleteTaskDto());
        var workerId = Engine.Unique("worker");
        var externalTasks = Engine.Client.Api<IExternalTaskApi>();
        var locked = (await externalTasks.FetchAndLockAsync(new FetchExternalTasksDto(workerId, 1, topics: new() { new FetchExternalTaskTopicDto(topic, 60_000) }))).Single();
        await externalTasks.HandleFailureAsync(locked.Id, new ExternalTaskFailureDto(workerId, "sweep failure", "details", 0, 0));
    }

    public async Task DisposeAsync()
    {
        if (deploymentId is not null)
        {
            await Engine.Client.Api<IDeploymentApi>().DeleteDeploymentAsync(deploymentId, cascade: true);
        }
    }
}

/// <summary>
/// Calls every GET operation of the generated client that has no required parameter and reads the answer, with data in the engine.
/// The operations come from the generated sources and the interfaces of the generated APIs (an optional parameter has a default),
/// not from a list written here.
/// </summary>
[Collection(EngineCollection.Name)]
[Trait("Category", "Integration")]
public class SweepIntegrationTests : IClassFixture<SweepFixture>
{
    /// <summary>
    /// GET operations without required parameters that the engine answers with an error, by design, on an engine in this state:
    /// the exact status, and why. Checked on every pin.
    /// </summary>
    private static readonly Dictionary<string, (int Status, string Why)> ErrorsByDesign = new()
    {
        ["HistoricTaskInstanceApi.GetHistoricTaskInstanceReport"] = (400, "the engine requires reportType, which the document does not mark as required: 'Parameter reportType is not set'"),
        ["HistoryCleanupApi.FindCleanupJob"] = (404, "no history cleanup job exists until a cleanup was scheduled: 'History cleanup jobs are empty'"),
        ["HistoryCleanupApi.FindCleanupJobs"] = (404, "no history cleanup job exists until a cleanup was scheduled: 'History cleanup jobs are empty'"),
        ["IdentityApi.GetPasswordPolicy"] = (404, "the image configures no password policy, and answers with the 404 of its web layer, not an engine error"),
    };

    public static IEnumerable<object[]> Operations() =>
        SourceModel.Operations.Where(o => o.Verb == "GET" && Method(o).GetParameters().All(p => p.HasDefaultValue || p.ParameterType == typeof(CancellationToken)))
            .Select(o => new object[] { o.Api + "." + o.Name });

    private static MethodInfo Method(Operation o) =>
        typeof(OperatonClient).Assembly.GetType("Kthoms.Operaton.RestClient.Api.I" + o.Api + "Async")!.GetMethod(o.Name + "Async")!;

    public SweepIntegrationTests(SweepFixture fixture) => _ = fixture;

    [Fact]
    public void FindsTheOperationsInTheGeneratedCode()
    {
        Assert.True(Operations().Count() > 80);
        foreach (var key in ErrorsByDesign.Keys)
        {
            Assert.Contains(Operations(), o => (string)o[0] == key);
        }
    }

    [Theory]
    [MemberData(nameof(Operations))]
    public async Task Call(string name)
    {
        var operation = SourceModel.Operations.Single(o => o.Api + "." + o.Name == name);
        var method = Method(operation);
        var api = typeof(OperatonClient).GetMethod(nameof(OperatonClient.Api))!.MakeGenericMethod(typeof(OperatonClient).Assembly.GetType("Kthoms.Operaton.RestClient.Api.I" + operation.Api)!).Invoke(Engine.Client, null)!;
        var arguments = method.GetParameters().Select(_ => Type.Missing).ToArray();
        async Task Run() => await (Task)method.Invoke(api, BindingFlags.Default | BindingFlags.OptionalParamBinding, null, arguments, null)!;
        if (!ErrorsByDesign.TryGetValue(name, out var expected))
        {
            // the answer is read by the client: JSON, text or bytes; a failure of any kind fails the test
            await Run();
            return;
        }

        var error = await Assert.ThrowsAsync<OperatonApiException>(Run);
        Assert.True(error.Status == expected.Status, "should answer " + expected.Status + ": " + expected.Why + " (got " + error.Status + ")");
    }
}
