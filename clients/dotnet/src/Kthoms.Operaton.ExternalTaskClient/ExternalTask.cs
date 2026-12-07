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
using System.Globalization;
using System.Text.Json.Nodes;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>A locked external task as fetched from the engine.</summary>
public sealed class ExternalTask
{
    private ExternalTask(IReadOnlyDictionary<string, Variable> variables, IReadOnlyDictionary<string, string> extensionProperties)
    {
        Variables = variables;
        ExtensionProperties = extensionProperties;
    }

    public required string Id { get; init; }

    public required string TopicName { get; init; }

    public string? WorkerId { get; init; }

    public string? ProcessInstanceId { get; init; }

    public string? ProcessDefinitionId { get; init; }

    public string? ProcessDefinitionKey { get; init; }

    public string? ProcessDefinitionVersionTag { get; init; }

    public string? ActivityId { get; init; }

    public string? ActivityInstanceId { get; init; }

    public string? ExecutionId { get; init; }

    public string? BusinessKey { get; init; }

    public string? TenantId { get; init; }

    /// <summary>Remaining retries; <c>null</c> when the task has not failed yet.</summary>
    public int? Retries { get; init; }

    public string? ErrorMessage { get; init; }

    public string? ErrorDetails { get; init; }

    public DateTimeOffset? LockExpirationTime { get; init; }

    public long Priority { get; init; }

    /// <summary>The fetched variables (all, or those named in <see cref="SubscriptionOptions.Variables"/>).</summary>
    public IReadOnlyDictionary<string, Variable> Variables { get; }

    /// <summary>Extension properties of the activity, when <see cref="SubscriptionOptions.IncludeExtensionProperties"/> is set.</summary>
    public IReadOnlyDictionary<string, string> ExtensionProperties { get; }

    /// <summary>The variable, or a <see cref="KeyNotFoundException"/> naming it and the task.</summary>
    public Variable GetVariable(string name) =>
        Variables.TryGetValue(name, out var v)
            ? v
            : throw new KeyNotFoundException($"external task {Id} (topic {TopicName}) has no variable '{name}' (fetched: {string.Join(", ", Variables.Keys)})");

    public bool TryGetVariable(string name, out Variable variable)
    {
        if (Variables.TryGetValue(name, out var v))
        {
            variable = v;
            return true;
        }

        variable = null!;
        return false;
    }

    internal static ExternalTask FromEngine(JsonObject o)
    {
        var variables = new Dictionary<string, Variable>(StringComparer.Ordinal);
        if (o["variables"] is JsonObject vars)
        {
            foreach (var (name, node) in vars)
            {
                try
                {
                    variables[name] = Variable.FromEngine(node);
                }
                catch (VariableException e)
                {
                    throw new VariableException($"variable '{name}': {e.Message}", e);
                }
            }
        }

        var extensions = new Dictionary<string, string>(StringComparer.Ordinal);
        if (o["extensionProperties"] is JsonArray props)
        {
            foreach (var p in props)
            {
                if (p is JsonObject po && Str(po, "name") is { } n)
                {
                    extensions[n] = Str(po, "value") ?? string.Empty;
                }
            }
        }

        return new ExternalTask(variables, extensions)
        {
            Id = Str(o, "id") ?? throw new VariableException("the task has no id"),
            TopicName = Str(o, "topicName") ?? throw new VariableException("the task has no topicName"),
            WorkerId = Str(o, "workerId"),
            ProcessInstanceId = Str(o, "processInstanceId"),
            ProcessDefinitionId = Str(o, "processDefinitionId"),
            ProcessDefinitionKey = Str(o, "processDefinitionKey"),
            ProcessDefinitionVersionTag = Str(o, "processDefinitionVersionTag"),
            ActivityId = Str(o, "activityId"),
            ActivityInstanceId = Str(o, "activityInstanceId"),
            ExecutionId = Str(o, "executionId"),
            BusinessKey = Str(o, "businessKey"),
            TenantId = Str(o, "tenantId"),
            Retries = o["retries"] is JsonValue r && r.TryGetValue<int>(out var retries) ? retries : null,
            ErrorMessage = Str(o, "errorMessage"),
            ErrorDetails = Str(o, "errorDetails"),
            LockExpirationTime = Str(o, "lockExpirationTime") is { } lock_ ? Variable.FromEngine(new JsonObject { ["type"] = "Date", ["value"] = lock_ }).AsDate() : null,
            Priority = o["priority"] is JsonValue p2 && p2.TryGetValue<long>(out var priority) ? priority : 0,
        };
    }

    private static string? Str(JsonObject o, string key) =>
        o[key] is JsonValue v && v.TryGetValue<string>(out var s) ? s : null;

    /// <summary>For logs.</summary>
    public override string ToString() => string.Create(CultureInfo.InvariantCulture, $"ExternalTask {Id} (topic {TopicName}, process instance {ProcessInstanceId})");
}
