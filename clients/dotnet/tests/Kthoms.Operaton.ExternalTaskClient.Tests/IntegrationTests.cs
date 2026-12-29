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
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

/// <summary>
/// End to end against a real engine (see <see cref="EngineFixture"/>): deploy the process, let the client work its external
/// task, assert the process result in the engine. Every test uses its own topic, so they share one engine.
/// </summary>
[Collection("engine")]
[Trait("Category", "Integration")]
public class IntegrationTests(EngineFixture engine)
{
    private static int counter;

    private static string Topic(string name) => $"{name}-{Environment.ProcessId}-{Interlocked.Increment(ref counter)}-{Guid.NewGuid().ToString("N")[..6]}";

    private static JsonObject Vars(params (string Name, string Type, JsonNode? Value)[] vars)
    {
        var o = new JsonObject();
        foreach (var (name, type, value) in vars)
        {
            o[name] = new JsonObject { ["value"] = value, ["type"] = type };
        }

        return o;
    }

    [Fact]
    public async Task A_task_is_completed_with_typed_variables_in_both_directions()
    {
        var topic = Topic("typed");
        var due = new DateTimeOffset(2024, 5, 17, 8, 30, 15, 123, TimeSpan.FromHours(2));
        var instance = await engine.StartAsync(topic, Vars(
            ("amount", "Double", 12.5),
            ("count", "Long", 7_000_000_000L),
            ("qty", "Integer", 3),
            ("customer", "String", "Zoë"),
            ("vip", "Boolean", true),
            ("due", "Date", "2024-05-17T08:30:15.123+0200"),
            ("profile", "Json", """{"tier":"gold","tags":["a","b"]}""")));

        var seen = new TaskCompletionSource<IReadOnlyDictionary<string, Variable>>(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, async (task, service, ct) =>
        {
            seen.TrySetResult(task.Variables);
            await service.CompleteAsync(
                new Dictionary<string, Variable>
                {
                    ["total"] = Variable.Of(task.GetVariable("amount").AsDouble() * task.GetVariable("qty").AsInt()),
                    ["big"] = Variable.Of(task.GetVariable("count").AsLong() + 1),
                    ["dueEcho"] = Variable.Of(task.GetVariable("due").AsDate()),
                    ["tier"] = Variable.Of(task.GetVariable("profile").AsJson()!["tier"]!.GetValue<string>()),
                    ["result"] = Variable.Json("""{"ok":true,"items":[1,2,3]}"""),
                    ["nothing"] = Variable.Null(),
                    ["report"] = Variable.File("r.txt", "text/plain", [104, 105]),
                    ["greeting"] = Variable.Of("hello " + task.GetVariable("customer").AsString()),
                },
                cancellationToken: ct);
        });
        client.Start();

        Assert.Equal("done", await engine.EndActivityAsync(instance));
        await client.StopAsync();

        var variables = await seen.Task;
        Assert.Equal(VariableType.Long, variables["count"].Type);
        Assert.Equal(VariableType.Integer, variables["qty"].Type);
        Assert.Equal(due.ToUniversalTime(), variables["due"].AsDate().ToUniversalTime());
        Assert.Equal("gold", variables["profile"].AsJson()!["tier"]!.GetValue<string>());

        Assert.Equal(37.5, (await engine.HistoryVariableAsync(instance, "total")).AsDouble());
        var big = await engine.HistoryVariableAsync(instance, "big");
        Assert.Equal(VariableType.Long, big.Type);
        Assert.Equal(7_000_000_001L, big.AsLong());
        Assert.Equal(due.ToUniversalTime(), (await engine.HistoryVariableAsync(instance, "dueEcho")).AsDate().ToUniversalTime());
        Assert.Equal("gold", (await engine.HistoryVariableAsync(instance, "tier")).AsString());
        Assert.Equal("hello Zoë", (await engine.HistoryVariableAsync(instance, "greeting")).AsString());
        var result = (await engine.HistoryVariableAsync(instance, "result")).AsJson()!;
        Assert.True(result["ok"]!.GetValue<bool>());
        Assert.Equal(3, result["items"]!.AsArray().Count);
        var report = await engine.HistoryVariableAsync(instance, "report");
        Assert.Equal(VariableType.File, report.Type);
        Assert.Equal("r.txt", report.FileName);
        Assert.Equal("text/plain", report.MimeType);
    }

    [Fact]
    public async Task A_bpmn_error_is_caught_by_the_error_boundary_event()
    {
        var topic = Topic("bpmn-error");
        var instance = await engine.StartAsync(topic);
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, (_, _, _) =>
            throw new BpmnErrorException("IT_ERROR", "rejected by the worker", new Dictionary<string, Variable> { ["reason"] = Variable.Of("no stock") }));
        client.Start();

        Assert.Equal("rejected", await engine.EndActivityAsync(instance));
        await client.StopAsync();
        Assert.Equal("no stock", (await engine.HistoryVariableAsync(instance, "reason")).AsString());
    }

    [Fact]
    public async Task Failures_count_the_retries_down_and_end_in_an_incident()
    {
        var topic = Topic("failure");
        var instance = await engine.StartAsync(topic);
        var calls = 0;
        await using var client = engine.NewClient(maxTasks: 5, defaultRetries: 2);
        client.Subscribe(topic, (_, _, _) =>
        {
            Interlocked.Increment(ref calls);
            throw new InvalidOperationException("service unavailable");
        });
        client.Start();

        var incident = await EngineFixture.UntilAsync("an incident", async () =>
        {
            var incidents = await engine.GetAsync($"/incident?processInstanceId={instance}");
            return incidents.AsArray().Count == 0 ? null : incidents[0];
        });
        await client.StopAsync();

        Assert.Equal("failedExternalTask", incident["incidentType"]!.GetValue<string>());
        Assert.Contains("service unavailable", incident["incidentMessage"]!.GetValue<string>(), StringComparison.Ordinal);
        Assert.Equal(2, Volatile.Read(ref calls)); // retries 2 -> 1 -> 0, then the engine stops handing it out
        var task = (await engine.GetAsync($"/external-task?processInstanceId={instance}"))[0]!;
        Assert.Equal(0, task["retries"]!.GetValue<int>());
    }

    [Fact]
    public async Task Business_key_and_process_variable_filters_select_the_tasks()
    {
        var topic = Topic("filters");
        var wanted = $"bk-wanted-{Guid.NewGuid():N}";
        var other = await engine.StartAsync(topic, Vars(("tier", "String", "silver")), $"bk-other-{Guid.NewGuid():N}");
        var matching = await engine.StartAsync(topic, Vars(("tier", "String", "gold")), wanted);

        var byKey = new List<string?>();
        await using (var client = engine.NewClient(5))
        {
            client.Subscribe(topic, (task, _, _) =>
            {
                lock (byKey)
                {
                    byKey.Add(task.BusinessKey);
                }

                return Task.CompletedTask;
            }, new SubscriptionOptions { BusinessKey = wanted });
            client.Start();
            Assert.Equal("done", await engine.EndActivityAsync(matching));
            await client.StopAsync();
        }

        Assert.Equal([wanted], byKey);
        Assert.Null((await engine.GetAsync($"/external-task?processInstanceId={other}"))[0]!["lockExpirationTime"]);

        // the remaining task is selected by a process variable
        var seenTier = new List<string?>();
        await using (var client = engine.NewClient(5))
        {
            client.Subscribe(topic, (task, _, _) =>
            {
                lock (seenTier)
                {
                    seenTier.Add(task.GetVariable("tier").AsString());
                }

                return Task.CompletedTask;
            }, new SubscriptionOptions { ProcessVariables = new Dictionary<string, object> { ["tier"] = "silver" }, Variables = ["tier"] });
            client.Start();
            Assert.Equal("done", await engine.EndActivityAsync(other));
            await client.StopAsync();
        }

        Assert.Equal(["silver"], seenTier);
    }

    [Fact]
    public async Task Only_the_named_variables_are_fetched_and_definition_filters_match()
    {
        var topic = Topic("fetch-subset");
        var instance = await engine.StartAsync(topic, Vars(("a", "String", "1"), ("b", "String", "2")));
        var definitionId = (await engine.GetAsync("/process-definition?key=dotnet-client-it&latestVersion=true"))[0]!["id"]!.GetValue<string>();

        IReadOnlyCollection<string>? names = null;
        string? definitionKey = null;
        string? activity = null;
        IReadOnlyDictionary<string, string>? extension = null;
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, (task, _, _) =>
        {
            names = task.Variables.Keys.ToList();
            definitionKey = task.ProcessDefinitionKey;
            activity = task.ActivityId;
            extension = task.ExtensionProperties;
            return Task.CompletedTask;
        }, new SubscriptionOptions
        {
            Variables = ["a"],
            ProcessDefinitionId = definitionId,
            ProcessDefinitionKeys = ["dotnet-client-it"],
            WithoutTenantId = true,
            IncludeExtensionProperties = true,
        });
        client.Start();

        Assert.Equal("done", await engine.EndActivityAsync(instance));
        await client.StopAsync();
        Assert.Equal(["a"], names);
        Assert.Equal("dotnet-client-it", definitionKey);
        Assert.Equal("doWork", activity);
        Assert.Empty(extension!);
    }

    [Fact]
    public async Task Extending_the_lock_moves_the_expiry_and_unlock_hands_the_task_out_again()
    {
        var topic = Topic("lock");
        var instance = await engine.StartAsync(topic);
        var calls = 0;
        DateTimeOffset? extendedExpiry = null;
        var firstCallSeen = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, async (task, service, ct) =>
        {
            if (Interlocked.Increment(ref calls) == 1)
            {
                await service.ExtendLockAsync(TimeSpan.FromMinutes(30), ct);
                var current = await engine.GetAsync($"/external-task/{task.Id}");
                extendedExpiry = DateTimeOffset.Parse(current["lockExpirationTime"]!.GetValue<string>().Replace("+0000", "+00:00"), System.Globalization.CultureInfo.InvariantCulture);
                firstCallSeen.SetResult();
                await service.UnlockAsync(ct);
            }
            else
            {
                await service.CompleteAsync(cancellationToken: ct);
            }
        });
        client.Start();

        Assert.Equal("done", await engine.EndActivityAsync(instance));
        await client.StopAsync();
        await firstCallSeen.Task;
        Assert.Equal(2, Volatile.Read(ref calls));
        Assert.True(extendedExpiry > DateTimeOffset.UtcNow.AddMinutes(20), $"lock expiry {extendedExpiry} was not extended");
    }

    [Fact]
    public async Task Stop_lets_a_task_in_flight_finish()
    {
        var topic = Topic("graceful");
        var instance = await engine.StartAsync(topic);
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = engine.NewClient(5);
        client.Subscribe(topic, async (_, service, ct) =>
        {
            started.SetResult();
            await release.Task;
            await service.CompleteAsync(new Dictionary<string, Variable> { ["finished"] = Variable.Of(true) }, cancellationToken: ct);
        });
        client.Start();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(60));

        var stopping = client.StopAsync();
        Assert.False(stopping.IsCompleted);
        release.SetResult();
        await stopping.WaitAsync(TimeSpan.FromSeconds(60));

        Assert.Equal("done", await engine.EndActivityAsync(instance));
        Assert.True((await engine.HistoryVariableAsync(instance, "finished")).AsBoolean());
    }

    [Fact]
    public async Task Credentials_are_accepted_by_an_engine_without_authentication()
    {
        var topic = Topic("auth");
        var instance = await engine.StartAsync(topic);
        await using var client = new ExternalTaskClient(new ExternalTaskClientOptions
        {
            BaseUrl = new Uri(engine.Url),
            Authentication = ClientAuth.Basic("demo", "demo"),
            AsyncResponseTimeout = TimeSpan.FromSeconds(5),
        });
        client.Subscribe(topic, (_, _, _) => Task.CompletedTask);
        client.Start();

        Assert.Equal("done", await engine.EndActivityAsync(instance));
        await client.StopAsync();
    }
}
