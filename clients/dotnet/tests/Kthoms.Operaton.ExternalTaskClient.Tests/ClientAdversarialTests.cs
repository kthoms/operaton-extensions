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

/// <summary>Adversarial behavior of the client against the in-memory transport: the engine rejects reports, answers with garbage or hands out too much.</summary>
public class ClientAdversarialTests
{
    private static ExternalTaskClientOptions Make(int maxTasks = 10, TimeSpan? shutdownTimeout = null) =>
        new()
        {
            BaseUrl = new Uri("http://engine.test/engine-rest"),
            WorkerId = "worker-1",
            MaxTasks = maxTasks,
            AsyncResponseTimeout = TimeSpan.FromSeconds(5),
            ShutdownTimeout = shutdownTimeout ?? TimeSpan.FromSeconds(10),
            Backoff = new BackoffOptions { Initial = TimeSpan.FromMilliseconds(10), Max = TimeSpan.FromMilliseconds(50) },
        };

    [Theory]
    [InlineData("complete", HttpStatusCode.NotFound)]
    [InlineData("complete", HttpStatusCode.InternalServerError)]
    [InlineData("failure", HttpStatusCode.NotFound)]
    [InlineData("failure", HttpStatusCode.InternalServerError)]
    [InlineData("bpmnError", HttpStatusCode.NotFound)]
    [InlineData("bpmnError", HttpStatusCode.InternalServerError)]
    public async Task A_rejected_report_is_logged_with_the_task_and_the_next_task_is_still_handled(string endpoint, HttpStatusCode status)
    {
        var engine = new FakeEngine();
        engine.Fail($"/external-task/t1/{endpoint}", status);
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        engine.EnqueueTasks(FakeEngine.TaskJson("t2", "topic-a"));
        var logger = new CapturingLogger();
        await using var client = new ExternalTaskClient(Make(), logger, engine.Client());
        client.Subscribe("topic-a", (_, _, _) => endpoint switch
        {
            "failure" => throw new InvalidOperationException("handler failed"),
            "bpmnError" => throw new BpmnErrorException("E"),
            _ => Task.CompletedTask,
        });
        client.Start();

        await engine.WaitForPathAsync($"/external-task/t2/{endpoint}");
        await client.StopAsync();

        Assert.Contains(logger.Errors, e => e.Contains("t1", StringComparison.Ordinal));
        // the rejected report is not retried against the engine: one request per task and endpoint
        Assert.Single(engine.Requests, r => r.Path.EndsWith($"/t1/{endpoint}", StringComparison.Ordinal));
    }

    [Fact]
    public async Task Tasks_beyond_what_was_requested_are_unlocked_and_never_handed_to_a_handler()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"), FakeEngine.TaskJson("t2", "topic-a"));
        var handled = new List<string>();
        await using var client = new ExternalTaskClient(Make(maxTasks: 1), httpClient: engine.Client());
        client.Subscribe("topic-a", (task, _, _) =>
        {
            lock (handled)
            {
                handled.Add(task.Id);
            }

            return Task.CompletedTask;
        });
        client.Start();

        await engine.WaitForPathAsync("/external-task/t2/unlock");
        await engine.WaitForPathAsync("/external-task/t1/complete");
        await client.StopAsync();

        Assert.Equal(["t1"], handled);
        Assert.DoesNotContain(engine.Requests, r => r.Path.EndsWith("/t2/complete", StringComparison.Ordinal));
    }

    [Theory]
    [InlineData("{\"message\":\"not an array\"}")]
    [InlineData("[42]")]
    [InlineData("not json at all")]
    public async Task A_malformed_fetch_answer_is_logged_and_polling_resumes(string body)
    {
        var engine = new FakeEngine();
        engine.EnqueueFetchRaw(body);
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        var logger = new CapturingLogger();
        await using var client = new ExternalTaskClient(Make(), logger, engine.Client());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        client.Start();

        await engine.WaitForPathAsync("/external-task/t1/complete");
        await client.StopAsync();

        Assert.NotEmpty(logger.Errors);
    }

    [Fact]
    public async Task A_handler_cancelled_by_the_shutdown_timeout_is_still_reported_as_failed_so_the_engine_does_not_wait_for_the_lock()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = new ExternalTaskClient(Make(shutdownTimeout: TimeSpan.FromMilliseconds(200)), httpClient: engine.Client());
        client.Subscribe("topic-a", async (_, _, ct) =>
        {
            started.SetResult();
            await Task.Delay(Timeout.Infinite, ct);
        });
        client.Start();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(20));

        await Assert.ThrowsAsync<ShutdownTimeoutException>(client.StopAsync);

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        Assert.Equal(2, failure.Body["retries"]!.GetValue<int>()); // DefaultRetries 3, counted down
        Assert.DoesNotContain(engine.Requests, r => r.Path.EndsWith("/t1/complete", StringComparison.Ordinal));
    }

    [Fact]
    public async Task A_handler_that_throws_while_the_client_stops_is_reported_and_stop_still_completes()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var client = new ExternalTaskClient(Make(), httpClient: engine.Client());
        client.Subscribe("topic-a", async (_, _, _) =>
        {
            started.SetResult();
            await release.Task;
            throw new InvalidOperationException("boom during shutdown");
        });
        client.Start();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(20));

        var stopping = client.StopAsync();
        release.SetResult();
        await stopping.WaitAsync(TimeSpan.FromSeconds(20));

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        Assert.Equal("boom during shutdown", failure.Body["errorMessage"]!.GetValue<string>());
    }

    [Fact]
    public async Task A_handler_that_outlives_the_shutdown_timeout_finishes_cleanly_after_the_client_is_disposed()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a"));
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var logger = new CapturingLogger();
        var client = new ExternalTaskClient(Make(shutdownTimeout: TimeSpan.FromMilliseconds(200)), logger, engine.Client());
        client.Subscribe("topic-a", async (_, _, _) =>
        {
            started.SetResult();
            await release.Task; // ignores the cancellation token: still running after the timeout and the disposal
        });
        client.Start();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(20));

        await Assert.ThrowsAsync<ShutdownTimeoutException>(client.StopAsync);
        await client.DisposeAsync();
        release.SetResult();

        await engine.WaitForPathAsync("/external-task/t1/complete");
        await Task.Delay(200); // the slot release after the report must not have thrown into an unobserved task
        Assert.Empty(logger.Errors);
    }

    [Fact]
    public async Task A_cancellation_that_is_not_the_shutdown_is_a_failure_that_counts_the_retries_down()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "topic-a", retries: 2));
        await using var client = new ExternalTaskClient(Make(), httpClient: engine.Client());
        client.Subscribe("topic-a", (_, _, _) => throw new OperationCanceledException("the handler's own timeout"));
        client.Start();

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        await client.StopAsync();

        Assert.Equal(1, failure.Body["retries"]!.GetValue<int>());
        Assert.Equal("the handler's own timeout", failure.Body["errorMessage"]!.GetValue<string>());
    }

    [Fact]
    public async Task A_task_without_an_id_is_logged_and_does_not_stop_the_client()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks("""{"topicName":"topic-a","variables":{}}""");
        engine.EnqueueTasks(FakeEngine.TaskJson("t2", "topic-a"));
        var logger = new CapturingLogger();
        await using var client = new ExternalTaskClient(Make(), logger, engine.Client());
        client.Subscribe("topic-a", (_, _, _) => Task.CompletedTask);
        client.Start();

        await engine.WaitForPathAsync("/external-task/t2/complete");
        await client.StopAsync();

        Assert.NotEmpty(logger.Errors);
    }
}
