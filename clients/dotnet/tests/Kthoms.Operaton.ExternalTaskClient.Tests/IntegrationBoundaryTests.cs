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

using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

/// <summary>
/// More end-to-end scenarios against the real engine (see <see cref="EngineFixture"/>): the long poll, null variables, and
/// reports the engine rejects (lock lost, task gone). Every test uses its own topic.
/// </summary>
[Collection("engine")]
[Trait("Category", "Integration")]
public class IntegrationBoundaryTests(EngineFixture engine)
{
    private static int counter;

    private static string Topic(string name) => $"{name}-{Environment.ProcessId}-{Interlocked.Increment(ref counter)}-{Guid.NewGuid().ToString("N")[..6]}";

    private ExternalTaskClient NewLongPollClient() =>
        new(
            new ExternalTaskClientOptions
            {
                BaseUrl = new Uri(engine.Url),
                MaxTasks = 5,
                AsyncResponseTimeout = TimeSpan.FromSeconds(60),
                ShutdownTimeout = TimeSpan.FromSeconds(30),
            });

    [Fact]
    public async Task The_long_poll_returns_as_soon_as_a_task_is_created_and_stop_cancels_a_poll_in_flight()
    {
        var topic = Topic("long-poll");
        var seen = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = NewLongPollClient();
        client.Subscribe(topic, (_, _, _) =>
        {
            seen.TrySetResult();
            return Task.CompletedTask;
        });
        client.Start();
        await Task.Delay(1500); // the client's fetch-and-lock is parked at the engine for up to 60 s (nothing to poll for yet)

        var clock = Stopwatch.StartNew();
        var instance = await engine.StartAsync(topic);
        await seen.Task.WaitAsync(TimeSpan.FromSeconds(30));
        Assert.True(clock.Elapsed < TimeSpan.FromSeconds(30), $"the task took {clock.Elapsed} to arrive: the poll did not wake up");
        Assert.Equal("done", await engine.EndActivityAsync(instance));

        clock.Restart();
        await client.StopAsync();
        Assert.True(clock.Elapsed < TimeSpan.FromSeconds(25), $"stop took {clock.Elapsed}: the poll in flight was not cancelled");
    }

    [Fact]
    public async Task Null_variables_and_every_scalar_type_round_trip_with_their_type()
    {
        var topic = Topic("null-roundtrip");
        var instance = await engine.StartAsync(topic, new System.Text.Json.Nodes.JsonObject
        {
            ["nothing"] = new System.Text.Json.Nodes.JsonObject { ["value"] = null, ["type"] = "Null" },
            ["flag"] = new System.Text.Json.Nodes.JsonObject { ["value"] = false, ["type"] = "Boolean" },
            ["small"] = new System.Text.Json.Nodes.JsonObject { ["value"] = -2147483648, ["type"] = "Integer" },
            ["empty"] = new System.Text.Json.Nodes.JsonObject { ["value"] = "", ["type"] = "String" },
        });
        var seen = new TaskCompletionSource<IReadOnlyDictionary<string, Variable>>(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, async (task, service, ct) =>
        {
            seen.TrySetResult(task.Variables);
            await service.CompleteAsync(
                new Dictionary<string, Variable>
                {
                    ["nothingEcho"] = task.GetVariable("nothing"),
                    ["flagEcho"] = Variable.Of(!task.GetVariable("flag").AsBoolean()),
                    ["smallEcho"] = Variable.Of(task.GetVariable("small").AsInt()),
                    ["emptyEcho"] = Variable.Of(task.GetVariable("empty").AsString()),
                    ["nullString"] = Variable.Of((string?)null),
                    ["zeroLong"] = Variable.Of(0L),
                    ["negativeDouble"] = Variable.Of(-0.5),
                },
                cancellationToken: ct);
        });
        client.Start();

        Assert.Equal("done", await engine.EndActivityAsync(instance));
        await client.StopAsync();

        var variables = await seen.Task;
        Assert.Equal(VariableType.Null, variables["nothing"].Type);
        Assert.Null(variables["nothing"].Value);
        Assert.Equal(VariableType.Boolean, variables["flag"].Type);
        Assert.Equal(int.MinValue, variables["small"].AsInt());
        Assert.Equal(string.Empty, variables["empty"].AsString());

        var nothing = await engine.HistoryVariableAsync(instance, "nothingEcho");
        Assert.Equal(VariableType.Null, nothing.Type);
        Assert.Null(nothing.Value);
        Assert.True((await engine.HistoryVariableAsync(instance, "flagEcho")).AsBoolean());
        Assert.Equal(int.MinValue, (await engine.HistoryVariableAsync(instance, "smallEcho")).AsInt());
        Assert.Equal(string.Empty, (await engine.HistoryVariableAsync(instance, "emptyEcho")).AsString());
        var nullString = await engine.HistoryVariableAsync(instance, "nullString");
        Assert.Equal(VariableType.String, nullString.Type);
        Assert.Null(nullString.AsString());
        var zero = await engine.HistoryVariableAsync(instance, "zeroLong");
        Assert.Equal(VariableType.Long, zero.Type);
        Assert.Equal(0L, zero.AsLong());
        Assert.Equal(-0.5, (await engine.HistoryVariableAsync(instance, "negativeDouble")).AsDouble());
    }

    [Fact]
    public async Task Reporting_for_a_task_locked_by_another_worker_is_rejected_by_the_engine_and_leaves_the_task_open()
    {
        var topic = Topic("foreign-lock");
        var instance = await engine.StartAsync(topic);
        var other = "other-worker-" + Guid.NewGuid().ToString("N")[..6];
        var fetch = new System.Text.Json.Nodes.JsonObject
        {
            ["workerId"] = other,
            ["maxTasks"] = 1,
            ["topics"] = new System.Text.Json.Nodes.JsonArray(new System.Text.Json.Nodes.JsonObject { ["topicName"] = topic, ["lockDuration"] = 300_000 }),
        };
        using var locked = await engine.Http.PostAsync(
            $"{engine.Url}/external-task/fetchAndLock",
            new StringContent(fetch.ToJsonString(), Encoding.UTF8, "application/json"));
        var lockedBody = System.Text.Json.Nodes.JsonNode.Parse(await locked.Content.ReadAsStringAsync())!.AsArray();
        Assert.Single(lockedBody);
        var task = ExternalTask.FromEngine(lockedBody[0]!.AsObject());

        await using var client = engine.NewClient(5);
        var complete = await Assert.ThrowsAsync<EngineApiException>(() => client.TaskService(task).CompleteAsync());
        Assert.True((int)complete.StatusCode >= 400, $"status {complete.StatusCode}");
        Assert.False(string.IsNullOrWhiteSpace(complete.EngineMessage), "the engine's message is carried by the exception");
        var failure = await Assert.ThrowsAsync<EngineApiException>(() => client.TaskService(task).HandleFailureAsync("not mine"));
        Assert.True((int)failure.StatusCode >= 400, $"status {failure.StatusCode}");
        var bpmnError = await Assert.ThrowsAsync<EngineApiException>(() => client.TaskService(task).HandleBpmnErrorAsync("IT_ERROR"));
        Assert.True((int)bpmnError.StatusCode >= 400, $"status {bpmnError.StatusCode}");

        // nothing of that reached the task: it is still locked by the other worker, who can finish it
        var current = await engine.GetAsync($"/external-task/{task.Id}");
        Assert.Equal(other, current["workerId"]!.GetValue<string>());
        Assert.Equal(3, current["retries"]?.GetValue<int>() ?? 3);
        using var done = await engine.Http.PostAsync(
            $"{engine.Url}/external-task/{task.Id}/complete",
            new StringContent(new System.Text.Json.Nodes.JsonObject { ["workerId"] = other }.ToJsonString(), Encoding.UTF8, "application/json"));
        Assert.Equal(HttpStatusCode.NoContent, done.StatusCode);
        Assert.Equal("done", await engine.EndActivityAsync(instance));
    }

    [Fact]
    public async Task Reporting_for_a_task_whose_process_instance_is_gone_throws_not_found_and_the_client_goes_on()
    {
        var topic = Topic("gone");
        var gone = await engine.StartAsync(topic);
        var rejection = new TaskCompletionSource<EngineApiException>(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, async (task, service, ct) =>
        {
            if (task.ProcessInstanceId == gone)
            {
                using var delete = await engine.Http.SendAsync(new HttpRequestMessage(HttpMethod.Delete, $"{engine.Url}/process-instance/{gone}"), ct);
                Assert.Equal(HttpStatusCode.NoContent, delete.StatusCode);
                try
                {
                    await service.CompleteAsync(cancellationToken: ct);
                    rejection.TrySetException(new InvalidOperationException("the engine completed a task of a deleted instance"));
                }
                catch (EngineApiException e)
                {
                    rejection.TrySetResult(e);
                }
            }
            else
            {
                await service.CompleteAsync(cancellationToken: ct);
            }
        });
        client.Start();

        var error = await rejection.Task.WaitAsync(TimeSpan.FromSeconds(60));
        Assert.Equal(HttpStatusCode.NotFound, error.StatusCode);

        var next = await engine.StartAsync(topic);
        Assert.Equal("done", await engine.EndActivityAsync(next));
        await client.StopAsync();
    }
}
