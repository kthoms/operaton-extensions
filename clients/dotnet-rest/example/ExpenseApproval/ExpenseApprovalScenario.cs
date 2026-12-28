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
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Examples.ExpenseApproval;

/// <summary>One expense after its decision, as the history of the engine tells it.</summary>
public sealed record ExpenseResult(string BusinessKey, string? State, string? EndedIn, IReadOnlyDictionary<string, object?> Variables);

/// <summary>What the scenario found.</summary>
public sealed record ExampleResult(
    string DeploymentId,
    IReadOnlyList<string?> DueSoon,
    IReadOnlyList<ExpenseResult> Expenses,
    int ErrorStatus,
    string? ErrorType,
    string? ErrorMessage);

/// <summary>
/// Deploys the expense approval process, submits two expenses, sets a due date on each approval task, finds the ones due soon,
/// decides both, reads the history, and shows what a failed call is.
/// </summary>
public static class ExpenseApprovalScenario
{
    public static async Task<ExampleResult> RunAsync(OperatonClient client, Action<string> log)
    {
        var deployments = client.Api<IDeploymentApi>();
        var definitions = client.Api<IProcessDefinitionApi>();
        var tasks = client.Api<ITaskApi>();

        // 1. deploy: a file keeps its name, which the engine stores as the name of the resource
        using var model = typeof(ExpenseApprovalScenario).Assembly.GetManifestResourceStream("expense-approval.bpmn")
            ?? throw new InvalidOperationException("expense-approval.bpmn is not embedded in the example");
        var bpmn = new MemoryStream();
        await model.CopyToAsync(bpmn);
        var deployment = await deployments.CreateDeploymentAsync(
            deploymentName: "expense-approval",
            data: OperatonFile.FromBytes("expense-approval.bpmn", bpmn.ToArray(), "text/xml"));
        log($"deployed {deployment.Name} ({deployment.Id}) at {deployment.DeploymentTime:O}");

        // 2. start two instances with typed variables: the type decides how the engine stores the value
        var submitted = new[]
        {
            (BusinessKey: "EXP-1001", Employee: "Alice", Amount: 89.9, Approve: true),
            (BusinessKey: "EXP-1002", Employee: "Bob", Amount: 12_400.0, Approve: false),
        };
        var instanceIds = new Dictionary<string, string>();
        foreach (var expense in submitted)
        {
            var instance = await definitions.StartProcessInstanceByKeyAsync(
                "expense-approval",
                new StartProcessInstanceDto(
                    businessKey: expense.BusinessKey,
                    variables: new()
                    {
                        ["employee"] = new VariableValueDto(expense.Employee, "String"),
                        ["amount"] = new VariableValueDto(expense.Amount, "Double"),
                    }));
            instanceIds[expense.BusinessKey] = instance.Id;
        }

        // 3. query the approval tasks and set a due date on each: dates are DateTimeOffset
        var approvals = await tasks.GetTasksAsync(processInstanceIdIn: string.Join(",", instanceIds.Values));
        var taskOf = approvals.ToDictionary(task => task.ProcessInstanceId);
        var now = DateTimeOffset.UtcNow;
        for (var index = 0; index < submitted.Length; index++)
        {
            var task = taskOf[instanceIds[submitted[index].BusinessKey]];
            // PUT /task/{id} replaces the whole task: every field that is not sent is cleared (assignee, owner,
            // description, follow-up date, priority). Start from the task that was read, change what you mean to
            var update = new TaskDto
            {
                Id = task.Id,
                Name = task.Name,
                Assignee = task.Assignee,
                Owner = task.Owner,
                Description = task.Description,
                FollowUp = task.FollowUp,
                Priority = task.Priority,
                TaskDefinitionKey = task.TaskDefinitionKey,
                ProcessInstanceId = task.ProcessInstanceId,
                ProcessDefinitionId = task.ProcessDefinitionId,
                ExecutionId = task.ExecutionId,
                Due = now.AddDays(index + 1),
            };
            await tasks.UpdateTaskAsync(task.Id, update);
        }

        // the date filters of GET /task are plain strings in the OpenAPI document: OperatonDates.Format writes the engine's form
        var dueSoon = await tasks.GetTasksAsync(
            processInstanceIdIn: string.Join(",", instanceIds.Values),
            dueBefore: OperatonDates.Format(now.AddHours(36)));
        var keyOf = instanceIds.ToDictionary(pair => pair.Value, pair => pair.Key);
        var dueKeys = dueSoon.Select(t => keyOf.GetValueOrDefault(t.ProcessInstanceId)).ToList();
        log($"due within 36 hours: {string.Join(", ", dueKeys)}");

        // 4. decide: complete each task with the decision as a Boolean variable
        foreach (var expense in submitted)
        {
            var task = taskOf[instanceIds[expense.BusinessKey]];
            await tasks.CompleteAsync(task.Id, new CompleteTaskDto(new() { ["approved"] = new VariableValueDto(expense.Approve, "Boolean") }));
        }

        // 5. read the history: how each instance ended, and the variables it holds
        var history = client.Api<IHistoricProcessInstanceApi>();
        var activities = client.Api<IHistoricActivityInstanceApi>();
        var variables = client.Api<IHistoricVariableInstanceApi>();
        var expenses = new List<ExpenseResult>();
        foreach (var expense in submitted)
        {
            var processInstanceId = instanceIds[expense.BusinessKey];
            var instance = (await history.GetHistoricProcessInstancesAsync(processInstanceId: processInstanceId)).FirstOrDefault();
            var ended = await activities.GetHistoricActivityInstancesAsync(processInstanceId: processInstanceId, activityType: "noneEndEvent");
            var held = await variables.GetHistoricVariableInstancesAsync(processInstanceId: processInstanceId);
            expenses.Add(new ExpenseResult(
                expense.BusinessKey,
                instance?.State.ToString(),
                ended.FirstOrDefault()?.ActivityName,
                held.ToDictionary(v => v.Name, v => (object?)v.Value)));
        }

        log(string.Join("; ", expenses.Select(e => $"{e.BusinessKey}: {e.EndedIn}")));

        // 6. an error: the task is gone, and the engine says so; OperatonApiException carries what it answered
        var firstTask = taskOf[instanceIds[submitted[0].BusinessKey]];
        try
        {
            await tasks.CompleteAsync(firstTask.Id, new CompleteTaskDto());
            throw new InvalidOperationException($"completing task {firstTask.Id} a second time should have failed");
        }
        catch (OperatonApiException error)
        {
            log($"completing it again: {error.Status} {error.EngineType}: {error.EngineMessage}");
            return new ExampleResult(deployment.Id, dueKeys, expenses, error.Status, error.EngineType, error.EngineMessage);
        }
    }
}
