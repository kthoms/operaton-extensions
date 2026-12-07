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
using System.Threading;
using System.Threading.Tasks;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>
/// Reports the outcome of one locked task. Completing, failing, reporting a BPMN error and unlocking settle the task;
/// settling twice throws <see cref="InvalidOperationException"/>.
/// </summary>
public interface ITaskService
{
    string TaskId { get; }

    bool IsSettled { get; }

    Task CompleteAsync(
        IReadOnlyDictionary<string, Variable>? variables = null,
        IReadOnlyDictionary<string, Variable>? localVariables = null,
        CancellationToken cancellationToken = default);

    /// <param name="message">Error message shown on the incident.</param>
    /// <param name="details">Error details (for example a stack trace).</param>
    /// <param name="retries">Remaining retries; <c>null</c> counts down from the task's retries (or the client default). At 0 the engine creates an incident.</param>
    /// <param name="retryTimeout">Delay before the task can be fetched again; <c>null</c> uses the client default.</param>
    /// <param name="cancellationToken">Cancels the request.</param>
    Task HandleFailureAsync(
        string message,
        string? details = null,
        int? retries = null,
        TimeSpan? retryTimeout = null,
        CancellationToken cancellationToken = default);

    Task HandleBpmnErrorAsync(
        string errorCode,
        string? message = null,
        IReadOnlyDictionary<string, Variable>? variables = null,
        CancellationToken cancellationToken = default);

    /// <summary>Sets the lock to expire <paramref name="newDuration"/> from now. Does not settle the task.</summary>
    Task ExtendLockAsync(TimeSpan newDuration, CancellationToken cancellationToken = default);

    /// <summary>Releases the lock so that another worker can fetch the task.</summary>
    Task UnlockAsync(CancellationToken cancellationToken = default);
}
