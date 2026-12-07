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
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Extensions.Logging;
using Microsoft.Extensions.Logging.Abstractions;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>
/// A handler for the tasks of one topic. Returning normally completes the task without variables, unless the handler settled
/// it through <paramref name="service"/>. Throwing <see cref="BpmnErrorException"/> reports a BPMN error, throwing
/// <see cref="TaskFailureException"/> a failure with explicit retries; any other exception is a failure that counts the
/// retries down. <paramref name="cancellationToken"/> is cancelled when the shutdown timeout elapsed.
/// </summary>
public delegate Task ExternalTaskHandler(ExternalTask task, ITaskService service, CancellationToken cancellationToken);

/// <summary>A topic subscription; <see cref="Unsubscribe"/> stops fetching that topic.</summary>
public sealed class Subscription
{
    private readonly Action unsubscribe;

    internal Subscription(string topic, Action unsubscribe)
    {
        Topic = topic;
        this.unsubscribe = unsubscribe;
    }

    public string Topic { get; }

    public void Unsubscribe() => unsubscribe();
}

/// <summary>
/// External task client: long-polling fetch-and-lock for all subscribed topics in one request, one handler invocation
/// per task, bounded by <see cref="ExternalTaskClientOptions.MaxTasks"/>. Call <see cref="Start"/> and
/// <see cref="StopAsync"/>, or <see cref="RunAsync"/>.
/// </summary>
public sealed class ExternalTaskClient : IAsyncDisposable
{
    private readonly ExternalTaskClientOptions options;
    private readonly ILogger logger;
    private readonly HttpClient http;
    private readonly bool ownsHttp;
    private readonly EngineApi api;
    private readonly ConcurrentDictionary<string, Registration> subscriptions = new(StringComparer.Ordinal);
    private readonly SemaphoreSlim slots;
    private readonly object gate = new();
    private CancellationTokenSource? loopStop;
    private CancellationTokenSource? handlerStop;
    private Task? loop;
    private bool disposed;

    public ExternalTaskClient(ExternalTaskClientOptions options, ILogger? logger = null, HttpClient? httpClient = null)
    {
        ArgumentNullException.ThrowIfNull(options);
        options.Validate();
        this.options = options;
        this.logger = logger ?? NullLogger.Instance;
        ownsHttp = httpClient is null;
        http = httpClient ?? new HttpClient { Timeout = Timeout.InfiniteTimeSpan };
        api = new EngineApi(http, options);
        slots = new SemaphoreSlim(options.MaxTasks, options.MaxTasks);
    }

    public string WorkerId => options.WorkerId;

    /// <summary>Subscribes to a topic, before or after <see cref="Start"/>. A topic can be subscribed once.</summary>
    public Subscription Subscribe(string topic, ExternalTaskHandler handler, SubscriptionOptions? subscriptionOptions = null)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(topic);
        ArgumentNullException.ThrowIfNull(handler);
        var topicOptions = subscriptionOptions ?? new SubscriptionOptions();
        _ = topicOptions.ToTopicJson(topic, options.LockDuration); // validates the options now, not at the first fetch
        var registration = new Registration(handler, topicOptions);
        if (!subscriptions.TryAdd(topic, registration))
        {
            throw new InvalidOperationException($"topic '{topic}' is already subscribed");
        }

        return new Subscription(topic, () => subscriptions.TryRemove(new KeyValuePair<string, Registration>(topic, registration)));
    }

    /// <summary>Starts fetching in the background.</summary>
    public void Start()
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            if (loop is not null)
            {
                throw new InvalidOperationException("the client is already started");
            }

            loopStop = new CancellationTokenSource();
            handlerStop = new CancellationTokenSource();
            var token = loopStop.Token;
            loop = Task.Run(() => RunPollLoopAsync(token), CancellationToken.None);
        }
    }

    /// <summary>
    /// Stops fetching (a long poll in flight is cancelled: tasks the engine locked for it become available again when their
    /// lock expires) and waits for running handlers, at most <see cref="ExternalTaskClientOptions.ShutdownTimeout"/>.
    /// </summary>
    /// <exception cref="ShutdownTimeoutException">Handlers were still running at the timeout; their token was cancelled.</exception>
    public async Task StopAsync()
    {
        Task running;
        CancellationTokenSource stop;
        CancellationTokenSource handlers;
        lock (gate)
        {
            running = loop ?? throw new InvalidOperationException("the client is not started");
            stop = loopStop!;
            handlers = handlerStop!;
            loop = null;
        }

        await stop.CancelAsync().ConfigureAwait(false);
        await running.ConfigureAwait(false);
        var acquired = 0;
        try
        {
            using var timeout = new CancellationTokenSource(options.ShutdownTimeout);
            try
            {
                for (; acquired < options.MaxTasks; acquired++)
                {
                    await slots.WaitAsync(timeout.Token).ConfigureAwait(false);
                }
            }
            catch (OperationCanceledException)
            {
                await handlers.CancelAsync().ConfigureAwait(false);
                throw new ShutdownTimeoutException(options.ShutdownTimeout, options.MaxTasks - acquired);
            }
        }
        finally
        {
            if (acquired > 0)
            {
                slots.Release(acquired);
            }

            stop.Dispose();
            handlers.Dispose();
        }
    }

    /// <summary>Starts, waits until <paramref name="cancellationToken"/> is cancelled (for example on Ctrl-C), then stops gracefully.</summary>
    public async Task RunAsync(CancellationToken cancellationToken)
    {
        Start();
        try
        {
            await Task.Delay(Timeout.Infinite, cancellationToken).ConfigureAwait(false);
        }
        catch (OperationCanceledException)
        {
            // the signal to stop: that is the way out, not an error
        }

        await StopAsync().ConfigureAwait(false);
    }

    /// <summary>A task service for a task outside of a handler (for example one kept for later).</summary>
    public ITaskService TaskService(ExternalTask task)
    {
        ArgumentNullException.ThrowIfNull(task);
        return new TaskService(api, task.Id, task.Retries, options);
    }

    public async ValueTask DisposeAsync()
    {
        bool started;
        lock (gate)
        {
            if (disposed)
            {
                return;
            }

            disposed = true;
            started = loop is not null;
        }

        try
        {
            if (started)
            {
                await StopAsync().ConfigureAwait(false);
            }
        }
        finally
        {
            // The slot semaphore is deliberately not disposed: a handler that outlived ShutdownTimeout still releases its slot
            // when it ends, and releasing a disposed semaphore would throw in a task nobody observes. SemaphoreSlim owns no
            // unmanaged resource unless AvailableWaitHandle is read, which this class never does; the GC reclaims it.
            if (ownsHttp)
            {
                http.Dispose();
            }
        }
    }

    /// <summary>The poll loop; an unexpected failure is logged at once (the loop task is only awaited at stop) and then rethrown to <see cref="StopAsync"/>.</summary>
    private async Task RunPollLoopAsync(CancellationToken stop)
    {
        try
        {
            await PollLoopAsync(stop).ConfigureAwait(false);
        }
        catch (Exception e)
        {
            logger.LogCritical(e, "the fetch loop stopped unexpectedly; no more tasks are fetched until the client is restarted");
            throw;
        }
    }

    /// <summary>Fire-and-forget with a guarantee: whatever escapes <paramref name="work"/> is logged, never left unobserved.</summary>
    private void Spawn(Func<Task> work, string what)
    {
        _ = Task.Run(
            async () =>
            {
                try
                {
                    await work().ConfigureAwait(false);
                }
                catch (Exception e)
                {
                    logger.LogError(e, "{What} failed unexpectedly", what);
                }
            },
            CancellationToken.None);
    }

    private async Task PollLoopAsync(CancellationToken stop)
    {
        var failures = 0;
        while (!stop.IsCancellationRequested)
        {
            try
            {
                await slots.WaitAsync(stop).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return;
            }

            var free = 1;
            while (free < options.MaxTasks && slots.Wait(0, CancellationToken.None))
            {
                free++;
            }

            var topics = subscriptions.ToArray();
            if (topics.Length == 0)
            {
                slots.Release(free);
                if (!await DelayAsync(options.Backoff.Initial, stop).ConfigureAwait(false))
                {
                    return;
                }

                continue;
            }

            IReadOnlyList<JsonObject> tasks;
            try
            {
                var topicJson = topics.Select(t => t.Value.Options.ToTopicJson(t.Key, options.LockDuration)).ToList();
                tasks = await api.FetchAndLockAsync(free, topicJson, stop).ConfigureAwait(false);
                failures = 0;
            }
            catch (OperationCanceledException) when (stop.IsCancellationRequested)
            {
                slots.Release(free);
                return;
            }
            catch (Exception e)
            {
                slots.Release(free);
                failures++;
                var delay = options.Backoff.DelayAfter(failures);
                logger.LogError(e, "fetch-and-lock failed ({Failures} in a row); retrying in {Delay}", failures, delay);
                if (!await DelayAsync(delay, stop).ConfigureAwait(false))
                {
                    return;
                }

                continue;
            }

            var accepted = Math.Min(tasks.Count, free);
            ReleaseSlots(free - accepted);
            for (var i = 0; i < tasks.Count; i++)
            {
                var task = tasks[i];
                if (i < accepted)
                {
                    Spawn(() => HandleAsync(task), "handling an external task");
                }
                else
                {
                    Spawn(() => UnlockAsync(task, "the engine returned more tasks than requested"), "unlocking an external task");
                }
            }

            if (tasks.Count == 0 && options.AsyncResponseTimeout == TimeSpan.Zero
                && !await DelayAsync(options.Backoff.Initial, stop).ConfigureAwait(false))
            {
                return;
            }
        }
    }

    private void ReleaseSlots(int count)
    {
        if (count > 0)
        {
            slots.Release(count);
        }
    }

    private static async Task<bool> DelayAsync(TimeSpan delay, CancellationToken stop)
    {
        try
        {
            await Task.Delay(delay, stop).ConfigureAwait(false);
            return true;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
    }

    /// <summary>Runs one task; never throws (what cannot be reported is logged, the lock then expires). Releases the slot.</summary>
    private async Task HandleAsync(JsonObject raw)
    {
        var id = raw["id"]?.ToString();
        try
        {
            ExternalTask task;
            try
            {
                task = ExternalTask.FromEngine(raw);
            }
            catch (VariableException e)
            {
                logger.LogError(e, "external task {TaskId} cannot be decoded; failing it without retries", id);
                if (id is null)
                {
                    logger.LogError("a fetched task has no id and cannot be reported; its lock will expire");
                    return;
                }

                var failing = new TaskService(api, id, 1, options);
                await failing.HandleFailureAsync("the client cannot decode the task: " + e.Message, e.ToString()).ConfigureAwait(false);
                return;
            }

            if (!subscriptions.TryGetValue(task.TopicName, out var registration))
            {
                logger.LogWarning("{Task} arrived for topic {Topic}, which is no longer subscribed; unlocking it", task, task.TopicName);
                await new TaskService(api, task.Id, task.Retries, options).UnlockAsync().ConfigureAwait(false);
                return;
            }

            var service = new TaskService(api, task.Id, task.Retries, options);
            var handlerToken = handlerStop?.Token ?? CancellationToken.None;
            try
            {
                await registration.Handler(task, service, handlerToken).ConfigureAwait(false);
            }
            catch (BpmnErrorException e) when (!service.IsSettled)
            {
                await service.HandleBpmnErrorAsync(e.ErrorCode, e.Message, e.Variables).ConfigureAwait(false);
            }
            catch (TaskFailureException e) when (!service.IsSettled)
            {
                logger.LogWarning(e, "{Task} failed", task);
                await service.HandleFailureAsync(e.Message, e.Details ?? e.ToString(), e.Retries, e.RetryTimeout).ConfigureAwait(false);
            }
            catch (Exception e) when (!service.IsSettled)
            {
                logger.LogWarning(e, "handler of {Task} threw", task);
                await service.HandleFailureAsync(e.Message, e.ToString()).ConfigureAwait(false);
            }

            if (!service.IsSettled)
            {
                await service.CompleteAsync().ConfigureAwait(false);
            }
        }
        catch (Exception e)
        {
            logger.LogError(e, "the result of external task {TaskId} could not be handled or reported; its lock will expire and the engine hands it out again", id);
        }
        finally
        {
            slots.Release();
        }
    }

    private async Task UnlockAsync(JsonObject raw, string reason)
    {
        var id = raw["id"]?.ToString();
        try
        {
            if (id is null)
            {
                throw new InvalidOperationException("the task has no id");
            }

            logger.LogWarning("unlocking external task {TaskId}: {Reason}", id, reason);
            await new TaskService(api, id, null, options).UnlockAsync().ConfigureAwait(false);
        }
        catch (Exception e)
        {
            logger.LogError(e, "external task {TaskId} could not be unlocked; its lock will expire", id);
        }
    }

    private sealed record Registration(ExternalTaskHandler Handler, SubscriptionOptions Options);
}
