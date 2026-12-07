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
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;

namespace Kthoms.Operaton.ExternalTaskClient;

internal sealed class TaskService(EngineApi api, string taskId, int? taskRetries, ExternalTaskClientOptions options) : ITaskService
{
    private readonly string escapedId = EscapeId(taskId);
    private int settled;

    public string TaskId => taskId;

    public bool IsSettled => Volatile.Read(ref settled) == 1;

    public async Task CompleteAsync(
        IReadOnlyDictionary<string, Variable>? variables = null,
        IReadOnlyDictionary<string, Variable>? localVariables = null,
        CancellationToken cancellationToken = default)
    {
        var body = Body();
        SetVariables(body, "variables", variables);
        SetVariables(body, "localVariables", localVariables);
        await SettleAsync(Path("complete"), body, cancellationToken).ConfigureAwait(false);
    }

    public async Task HandleFailureAsync(
        string message,
        string? details = null,
        int? retries = null,
        TimeSpan? retryTimeout = null,
        CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(message);
        var remaining = retries ?? NextRetries();
        if (remaining < 0)
        {
            throw new ArgumentOutOfRangeException(nameof(retries), retries, "retries must not be negative");
        }

        var timeout = retryTimeout ?? options.RetryTimeout;
        if (timeout < TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(nameof(retryTimeout), timeout, "the retry timeout must not be negative");
        }

        var body = Body();
        body["errorMessage"] = message;
        if (details is not null)
        {
            body["errorDetails"] = details;
        }

        body["retries"] = remaining;
        body["retryTimeout"] = (long)timeout.TotalMilliseconds;
        await SettleAsync(Path("failure"), body, cancellationToken).ConfigureAwait(false);
    }

    public async Task HandleBpmnErrorAsync(
        string errorCode,
        string? message = null,
        IReadOnlyDictionary<string, Variable>? variables = null,
        CancellationToken cancellationToken = default)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(errorCode);
        var body = Body();
        body["errorCode"] = errorCode;
        if (message is not null)
        {
            body["errorMessage"] = message;
        }

        SetVariables(body, "variables", variables);
        await SettleAsync(Path("bpmnError"), body, cancellationToken).ConfigureAwait(false);
    }

    public async Task ExtendLockAsync(TimeSpan newDuration, CancellationToken cancellationToken = default)
    {
        if (newDuration <= TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(nameof(newDuration), newDuration, "the new lock duration must be positive");
        }

        EnsureOpen();
        var body = Body();
        body["newDuration"] = (long)newDuration.TotalMilliseconds;
        await api.PostAsync(Path("extendLock"), body, options.RequestTimeout, cancellationToken).ConfigureAwait(false);
    }

    public Task UnlockAsync(CancellationToken cancellationToken = default) =>
        SettleAsync(Path("unlock"), new JsonObject(), cancellationToken);

    private string Path(string action) => $"external-task/{escapedId}/{action}";

    /// <summary>The id as one path segment. A bare "." or ".." would be resolved away by URI normalization and address another resource, so it is rejected.</summary>
    private static string EscapeId(string id)
    {
        ArgumentException.ThrowIfNullOrEmpty(id);
        return id is "." or ".."
            ? throw new ArgumentException($"external task id '{id}' cannot be used as a path segment", nameof(id))
            : Uri.EscapeDataString(id);
    }

    private int NextRetries() => taskRetries is { } r ? Math.Max(r - 1, 0) : options.DefaultRetries - 1;

    private JsonObject Body() => new() { ["workerId"] = options.WorkerId };

    private void EnsureOpen()
    {
        if (IsSettled)
        {
            throw new InvalidOperationException($"external task {taskId} is already settled (completed, failed, BPMN error or unlocked)");
        }
    }

    private async Task SettleAsync(string path, JsonObject body, CancellationToken cancellationToken)
    {
        EnsureOpen();
        await api.PostAsync(path, body, options.RequestTimeout, cancellationToken).ConfigureAwait(false);
        Volatile.Write(ref settled, 1);
    }

    private static void SetVariables(JsonObject body, string key, IReadOnlyDictionary<string, Variable>? variables)
    {
        if (variables is null || variables.Count == 0)
        {
            return;
        }

        var o = new JsonObject();
        foreach (var (name, variable) in variables)
        {
            o[name] = variable.ToEngine();
        }

        body[key] = o;
    }
}
