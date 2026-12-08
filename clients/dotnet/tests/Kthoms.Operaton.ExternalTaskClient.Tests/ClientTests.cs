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
using System.Net;
using System.Threading;
using System.Threading.Tasks;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

/// <summary>Client behavior against the in-memory transport: what the client sends and how it reacts. Engine behavior is covered by the integration tests.</summary>
public class ClientTests
{
    private static ExternalTaskClientOptions Make(
        int maxTasks = 10,
        ClientAuth? auth = null,
        TimeSpan? shutdownTimeout = null,
        int defaultRetries = 3,
        BackoffOptions? backoff = null) =>
        new()
        {
            BaseUrl = new Uri("http://engine.test/engine-rest"),
            WorkerId = "worker-1",
            MaxTasks = maxTasks,
            Authentication = auth,
            AsyncResponseTimeout = TimeSpan.FromSeconds(5),
            RetryTimeout = TimeSpan.FromSeconds(7),
            DefaultRetries = defaultRetries,
            ShutdownTimeout = shutdownTimeout ?? TimeSpan.FromSeconds(10),
            Backoff = backoff ?? new BackoffOptions { Initial = TimeSpan.FromMilliseconds(10), Max = TimeSpan.FromMilliseconds(50) },
        };

    private static ExternalTaskClient NewClient(FakeEngine engine, ExternalTaskClientOptions options) =>
        new(options, httpClient: engine.Client());

    [Fact]
    public async Task Fetch_and_lock_sends_the_worker_the_topics_and_the_credentials()
    {
        var engine = new FakeEngine();
        await using var client = NewClient(engine, Make(maxTasks: 4, auth: ClientAuth.Basic("demo", "demo")));
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask, new SubscriptionOptions { Variables = ["x"] });
        client.Start();

        var fetch = await engine.WaitForPathAsync("/external-task/fetchAndLock");
        await client.StopAsync();

        Assert.Equal("/engine-rest/external-task/fetchAndLock", fetch.Path);
        Assert.Equal("worker-1", fetch.Body["workerId"]!.GetValue<string>());
        Assert.Equal(4, fetch.Body["maxTasks"]!.GetValue<int>());
        Assert.Equal(5000, fetch.Body["asyncResponseTimeout"]!.GetValue<long>());
        Assert.True(fetch.Body["usePriority"]!.GetValue<bool>());
        Assert.Equal("topic-a", fetch.Body["topics"]![0]!["topicName"]!.GetValue<string>());
        Assert.Equal("Basic ZGVtbzpkZW1v", fetch.Authorization);
    }

    [Theory]
    [InlineData("complete")]
    [InlineData("failure")]
    [InlineData("bpmnError")]
    [InlineData("extendLock")]
    [InlineData("unlock")]
    public async Task The_task_id_is_one_escaped_path_segment_in_every_task_request(string action)
    {
        const string Id = "a/b?c#d/../e%f g";
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson(Id, "topic-a"));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", async (_, service, ct) =>
        {
            switch (action)
            {
                case "complete":
                    await service.CompleteAsync(cancellationToken: ct);
                    break;
                case "failure":
                    await service.HandleFailureAsync("m", cancellationToken: ct);
                    break;
                case "bpmnError":
                    await service.HandleBpmnErrorAsync("E", cancellationToken: ct);
                    break;
                case "extendLock":
                    await service.ExtendLockAsync(TimeSpan.FromSeconds(5), ct);
                    break;
                default:
                    await service.UnlockAsync(ct);
                    break;
            }
        });
        client.Start();

        var request = await engine.WaitForPathAsync("/" + action);
        await client.StopAsync();

        Assert.Equal($"/engine-rest/external-task/a%2Fb%3Fc%23d%2F..%2Fe%25f%20g/{action}", request.Path);
    }

    [Theory]
    [InlineData(".")]
    [InlineData("..")]
    public void A_task_id_that_is_a_dot_segment_is_rejected_not_resolved_to_another_resource(string id)
    {
        var engine = new FakeEngine();
        var client = NewClient(engine, Make());
        var task = ExternalTask.FromEngine(System.Text.Json.Nodes.JsonNode.Parse(FakeEngine.TaskJson(id, "topic-a"))!.AsObject());

        Assert.Throws<ArgumentException>(() => client.TaskService(task));
    }

    [Fact]
    public async Task Bearer_credentials_are_sent_on_every_request()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        await using var client = NewClient(engine, Make(auth: ClientAuth.Bearer("tok-123")));
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        client.Start();

        var complete = await engine.WaitForPathAsync("/external-task/t1/complete");
        await client.StopAsync();

        Assert.Equal("Bearer tok-123", complete.Authorization);
        Assert.All(engine.Requests, r => Assert.Equal("Bearer tok-123", r.Authorization));
    }

    [Fact]
    public async Task A_handler_that_returns_completes_the_task_with_the_variables_it_set()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a", """{"amount":{"type":"Double","value":12.5},"n":{"type":"Long","value":9}}"""));
        await using var client = NewClient(engine, Make());
        ExternalTask? seen = null;
        client.Subscribe("topic-a", async (task, service, ct) =>
        {
            seen = task;
            await service.CompleteAsync(
                new Dictionary<string, Variable> { ["approved"] = Variable.Of(true), ["score"] = Variable.Of(7) },
                new Dictionary<string, Variable> { ["scratch"] = Variable.Of("x") },
                ct);
        });
        client.Start();

        var complete = await engine.WaitForPathAsync("/external-task/t1/complete");
        await client.StopAsync();

        Assert.Equal(12.5, seen!.GetVariable("amount").AsDouble());
        Assert.Equal(9L, seen.GetVariable("n").AsLong());
        Assert.Equal("pi-t1", seen.ProcessInstanceId);
        Assert.Equal("worker-1", complete.Body["workerId"]!.GetValue<string>());
        Assert.True(complete.Body["variables"]!["approved"]!["value"]!.GetValue<bool>());
        Assert.Equal("Integer", complete.Body["variables"]!["score"]!["type"]!.GetValue<string>());
        Assert.Equal("x", complete.Body["localVariables"]!["scratch"]!["value"]!.GetValue<string>());
        Assert.Single(engine.Requests, r => r.Path.EndsWith("/complete", StringComparison.Ordinal)); // not completed twice
    }

    [Fact]
    public async Task Returning_without_settling_completes_without_variables()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        client.Start();

        var complete = await engine.WaitForPathAsync("/external-task/t1/complete");
        await client.StopAsync();

        Assert.Null(complete.Body["variables"]);
    }

    [Fact]
    public async Task A_bpmn_error_exception_reports_the_error_code_and_variables()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) =>
            throw new BpmnErrorException("FRAUD", "too risky", new Dictionary<string, Variable> { ["score"] = Variable.Of(90) }));
        client.Start();

        var error = await engine.WaitForPathAsync("/external-task/t1/bpmnError");
        await client.StopAsync();

        Assert.Equal("FRAUD", error.Body["errorCode"]!.GetValue<string>());
        Assert.Equal("too risky", error.Body["errorMessage"]!.GetValue<string>());
        Assert.Equal(90, error.Body["variables"]!["score"]!["value"]!.GetValue<int>());
        Assert.DoesNotContain(engine.Requests, r => r.Path.EndsWith("/complete", StringComparison.Ordinal));
    }

    [Theory]
    [InlineData(null, 2)] // first failure: DefaultRetries (3) - 1
    [InlineData(3, 2)]
    [InlineData(1, 0)]
    [InlineData(0, 0)] // never below zero
    public async Task A_failing_handler_counts_the_retries_down(int? taskRetries, int expected)
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a", retries: taskRetries));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) => throw new InvalidOperationException("db down"));
        client.Start();

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        await client.StopAsync();

        Assert.Equal("db down", failure.Body["errorMessage"]!.GetValue<string>());
        Assert.Contains("InvalidOperationException", failure.Body["errorDetails"]!.GetValue<string>(), StringComparison.Ordinal);
        Assert.Equal(expected, failure.Body["retries"]!.GetValue<int>());
        Assert.Equal(7000, failure.Body["retryTimeout"]!.GetValue<long>());
    }

    [Fact]
    public async Task A_task_failure_exception_carries_its_own_retries_and_timeout()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a", retries: 5));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) =>
            throw new TaskFailureException("explicit", "the details", retries: 0, retryTimeout: TimeSpan.FromSeconds(1)));
        client.Start();

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        await client.StopAsync();

        Assert.Equal(0, failure.Body["retries"]!.GetValue<int>());
        Assert.Equal(1000, failure.Body["retryTimeout"]!.GetValue<long>());
        Assert.Equal("the details", failure.Body["errorDetails"]!.GetValue<string>());
    }

    [Fact]
    public async Task Extend_lock_and_unlock_are_sent_and_unlock_settles_the_task()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", async (_, service, ct) =>
        {
            await service.ExtendLockAsync(TimeSpan.FromMinutes(2), ct);
            Assert.False(service.IsSettled);
            await service.UnlockAsync(ct);
            Assert.True(service.IsSettled);
            await Assert.ThrowsAsync<InvalidOperationException>(() => service.CompleteAsync(cancellationToken: ct));
        });
        client.Start();

        var extend = await engine.WaitForPathAsync("/external-task/t1/extendLock");
        await engine.WaitForPathAsync("/external-task/t1/unlock");
        await client.StopAsync();

        Assert.Equal(120_000, extend.Body["newDuration"]!.GetValue<long>());
        Assert.DoesNotContain(engine.Requests, r => r.Path.EndsWith("/complete", StringComparison.Ordinal));
        Assert.DoesNotContain(engine.Requests, r => r.Path.EndsWith("/failure", StringComparison.Ordinal));
    }

    [Fact]
    public async Task A_task_that_cannot_be_decoded_is_failed_without_retries()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a", """{"n":{"type":"Integer","value":"nope"}}"""));
        await using var client = NewClient(engine, Make());
        var called = false;
        client.Subscribe("topic-a", (_, _, _) =>
        {
            called = true;
            return Task.CompletedTask;
        });
        client.Start();

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        await client.StopAsync();

        Assert.False(called);
        Assert.Equal(0, failure.Body["retries"]!.GetValue<int>());
        Assert.Contains("n", failure.Body["errorMessage"]!.GetValue<string>(), StringComparison.Ordinal);
    }

    [Fact]
    public async Task A_task_of_an_unsubscribed_topic_is_unlocked()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "gone"));
        await using var client = NewClient(engine, Make());
        client.Subscribe("kept", (_, _, _) => Task.CompletedTask);
        client.Subscribe("gone", (_, _, _) => Task.CompletedTask).Unsubscribe();
        client.Start();

        await engine.WaitForPathAsync("/external-task/t1/unlock");
        await client.StopAsync();
    }

    [Fact]
    public async Task A_failed_fetch_backs_off_and_polling_resumes()
    {
        var engine = new FakeEngine();
        engine.EnqueueFetchError(HttpStatusCode.InternalServerError);
        engine.EnqueueFetchError(HttpStatusCode.ServiceUnavailable);
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        client.Start();

        await engine.WaitForPathAsync("/external-task/t1/complete");
        await client.StopAsync();

        Assert.True(engine.Requests.Count(r => r.Path.EndsWith("/fetchAndLock", StringComparison.Ordinal)) >= 3);
    }

    [Fact]
    public async Task A_failed_report_is_logged_and_does_not_stop_the_client()
    {
        var engine = new FakeEngine();
        engine.Fail("/external-task/t1/complete", HttpStatusCode.NotFound);
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        engine.EnqueueTasks(FakeEngine.TaskJson("t2", "topic-a"));
        var logger = new CapturingLogger();
        await using var client = new ExternalTaskClient(Make(), logger, engine.Client());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        client.Start();

        await engine.WaitForPathAsync("/external-task/t2/complete");
        await client.StopAsync();

        Assert.Contains(logger.Errors, e => e.Contains("t1", StringComparison.Ordinal));
    }

    [Fact]
    public async Task Never_more_tasks_run_at_once_than_max_tasks()
    {
        var engine = new FakeEngine();
        string[] ids = ["t1", "t2", "t3", "t4"];
        engine.EnqueueBacklog(ids.Select(id => FakeEngine.TaskJson(id, "topic-a")).ToArray());
        var running = 0;
        var peak = 0;
        var started = ids.ToDictionary(id => id, _ => new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously));
        var gates = ids.ToDictionary(id => id, _ => new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously));
        await using var client = NewClient(engine, Make(maxTasks: 2));
        client.Subscribe("topic-a", async (task, _, ct) =>
        {
            InterlockedMax(ref peak, Interlocked.Increment(ref running));
            started[task.Id].SetResult();
            try
            {
                await gates[task.Id].Task.WaitAsync(ct);
            }
            finally
            {
                Interlocked.Decrement(ref running);
            }
        });
        client.Start();

        // both slots fill; each next task can start only after a running one has finished
        await started["t1"].Task.WaitAsync(TimeSpan.FromSeconds(20));
        await started["t2"].Task.WaitAsync(TimeSpan.FromSeconds(20));
        gates["t1"].SetResult();
        await started["t3"].Task.WaitAsync(TimeSpan.FromSeconds(20));
        gates["t2"].SetResult();
        await started["t4"].Task.WaitAsync(TimeSpan.FromSeconds(20));
        gates["t3"].SetResult();
        gates["t4"].SetResult();
        await engine.WaitForPathAsync("/external-task/t4/complete");
        await client.StopAsync();

        Assert.True(peak <= 2, $"{peak} handlers ran at once");
        Assert.DoesNotContain(engine.Requests, r => r.Path.EndsWith("/unlock", StringComparison.Ordinal));
        Assert.All(
            engine.Requests.Where(r => r.Path.EndsWith("/fetchAndLock", StringComparison.Ordinal)),
            r => Assert.True(r.Body["maxTasks"]!.GetValue<int>() <= 2));
    }

    [Fact]
    public async Task Stop_waits_for_the_handlers_in_flight()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", async (_, _, _) =>
        {
            started.SetResult();
            await release.Task;
        });
        client.Start();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(20));

        var stopping = client.StopAsync();
        Assert.False(stopping.IsCompleted, "stop must wait for the running handler");
        release.SetResult();
        await stopping.WaitAsync(TimeSpan.FromSeconds(20));

        Assert.Contains(engine.Requests, r => r.Path.EndsWith("/t1/complete", StringComparison.Ordinal));
    }

    [Fact]
    public async Task Stop_reports_a_shutdown_timeout_and_cancels_the_handlers()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var cancelled = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = NewClient(engine, Make(shutdownTimeout: TimeSpan.FromMilliseconds(200)));
        client.Subscribe("topic-a", async (_, _, ct) =>
        {
            started.SetResult();
            try
            {
                await Task.Delay(Timeout.Infinite, ct);
            }
            catch (OperationCanceledException)
            {
                cancelled.SetResult();
                throw;
            }
        });
        client.Start();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(20));

        await Assert.ThrowsAsync<ShutdownTimeoutException>(client.StopAsync);
        await cancelled.Task.WaitAsync(TimeSpan.FromSeconds(20));
    }

    [Fact]
    public async Task Misuse_fails_loudly()
    {
        var engine = new FakeEngine();
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        Assert.Throws<InvalidOperationException>(() => client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask));
        Assert.Throws<ArgumentOutOfRangeException>(() => client.Subscribe("t", (_, _, _) => Task.CompletedTask, new SubscriptionOptions { LockDuration = TimeSpan.Zero }));
        await Assert.ThrowsAsync<InvalidOperationException>(client.StopAsync);
        client.Start();
        Assert.Throws<InvalidOperationException>(client.Start);
        await client.StopAsync();
        Assert.Throws<ArgumentOutOfRangeException>(() => new ExternalTaskClient(new ExternalTaskClientOptions { BaseUrl = new Uri("http://x/"), MaxTasks = 0 }));
    }

    [Fact]
    public async Task Run_starts_waits_for_the_signal_and_stops_gracefully()
    {
        var engine = new FakeEngine();
        await using var client = NewClient(engine, Make());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        using var signal = new CancellationTokenSource();
        var run = client.RunAsync(signal.Token);
        await engine.WaitForPathAsync("/external-task/fetchAndLock");
        Assert.False(run.IsCompleted);

        await signal.CancelAsync();
        await run.WaitAsync(TimeSpan.FromSeconds(20));
    }

    private static void InterlockedMax(ref int target, int value)
    {
        int current;
        do
        {
            current = Volatile.Read(ref target);
        }
        while (value > current && Interlocked.CompareExchange(ref target, value, current) != current);
    }
}
