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
using System.Net;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>The engine answered a REST call with an error status.</summary>
public sealed class EngineApiException : Exception
{
    public EngineApiException(HttpStatusCode statusCode, string? engineType, string? engineMessage, string request)
        : base($"{request} failed with HTTP {(int)statusCode}: {engineType} {engineMessage}".TrimEnd())
    {
        StatusCode = statusCode;
        EngineType = engineType;
        EngineMessage = engineMessage;
    }

    public HttpStatusCode StatusCode { get; }

    /// <summary>The <c>type</c> of the engine's error body (an exception class name), when it sent one.</summary>
    public string? EngineType { get; }

    public string? EngineMessage { get; }
}

/// <summary>A variable has another type than asked for, or its engine representation cannot be decoded.</summary>
public sealed class VariableException : Exception
{
    public VariableException(string message)
        : base(message)
    {
    }

    public VariableException(string message, Exception inner)
        : base(message, inner)
    {
    }
}

/// <summary>Thrown by a handler to report a BPMN error (<c>handleBpmnError</c>): an error boundary or event sub-process with this code catches it.</summary>
public sealed class BpmnErrorException : Exception
{
    public BpmnErrorException(string errorCode, string? message = null, IReadOnlyDictionary<string, Variable>? variables = null)
        : base(message ?? errorCode)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(errorCode);
        ErrorCode = errorCode;
        Variables = variables;
    }

    public string ErrorCode { get; }

    public IReadOnlyDictionary<string, Variable>? Variables { get; }
}

/// <summary>Thrown by a handler to report a failure with explicit details, retries or retry timeout (<c>handleFailure</c>).</summary>
public sealed class TaskFailureException : Exception
{
    public TaskFailureException(string message, string? details = null, int? retries = null, TimeSpan? retryTimeout = null, Exception? inner = null)
        : base(message, inner)
    {
        Details = details;
        Retries = retries;
        RetryTimeout = retryTimeout;
    }

    public string? Details { get; }

    /// <summary>Remaining retries; <c>null</c> counts down from the task's retries (or the default).</summary>
    public int? Retries { get; }

    public TimeSpan? RetryTimeout { get; }
}

/// <summary>Handlers were still running when <see cref="ExternalTaskClientOptions.ShutdownTimeout"/> elapsed; their cancellation token was cancelled.</summary>
public sealed class ShutdownTimeoutException : Exception
{
    public ShutdownTimeoutException(TimeSpan timeout, int running)
        : base($"{running} task handler(s) did not finish within {timeout}")
    {
    }
}
