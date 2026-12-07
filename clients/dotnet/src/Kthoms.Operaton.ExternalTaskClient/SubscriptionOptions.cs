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

/// <summary>Options of one topic subscription: lock duration, variables to fetch and the filters.</summary>
public sealed class SubscriptionOptions
{
    /// <summary>Lock duration of this topic; the client's default when <c>null</c>.</summary>
    public TimeSpan? LockDuration { get; init; }

    /// <summary>Names of the variables to fetch; <c>null</c> fetches all.</summary>
    public IReadOnlyCollection<string>? Variables { get; init; }

    /// <summary>Fetch the variables as local variables of the task's execution.</summary>
    public bool LocalVariables { get; init; }

    public string? BusinessKey { get; init; }

    public string? ProcessDefinitionId { get; init; }

    public IReadOnlyCollection<string>? ProcessDefinitionIds { get; init; }

    public string? ProcessDefinitionKey { get; init; }

    public IReadOnlyCollection<string>? ProcessDefinitionKeys { get; init; }

    public string? ProcessDefinitionVersionTag { get; init; }

    public IReadOnlyCollection<string>? TenantIds { get; init; }

    public bool WithoutTenantId { get; init; }

    /// <summary>Only tasks of process instances whose variables have these values (string, bool, int, long or double).</summary>
    public IReadOnlyDictionary<string, object>? ProcessVariables { get; init; }

    public bool IncludeExtensionProperties { get; init; }

    internal JsonObject ToTopicJson(string topic, TimeSpan defaultLockDuration)
    {
        var lockDuration = LockDuration ?? defaultLockDuration;
        if (lockDuration <= TimeSpan.Zero)
        {
            throw new ArgumentOutOfRangeException(nameof(LockDuration), lockDuration, "the lock duration must be positive");
        }

        var o = new JsonObject
        {
            ["topicName"] = topic,
            ["lockDuration"] = (long)lockDuration.TotalMilliseconds,
        };
        if (Variables is not null)
        {
            o["variables"] = Array(Variables);
        }

        if (LocalVariables)
        {
            o["localVariables"] = true;
        }

        Set(o, "businessKey", BusinessKey);
        Set(o, "processDefinitionId", ProcessDefinitionId);
        SetArray(o, "processDefinitionIdIn", ProcessDefinitionIds);
        Set(o, "processDefinitionKey", ProcessDefinitionKey);
        SetArray(o, "processDefinitionKeyIn", ProcessDefinitionKeys);
        Set(o, "processDefinitionVersionTag", ProcessDefinitionVersionTag);
        SetArray(o, "tenantIdIn", TenantIds);
        if (WithoutTenantId)
        {
            o["withoutTenantId"] = true;
        }

        if (ProcessVariables is not null)
        {
            var pv = new JsonObject();
            foreach (var (name, value) in ProcessVariables)
            {
                pv[name] = value switch
                {
                    string s => JsonValue.Create(s),
                    bool b => JsonValue.Create(b),
                    int i => JsonValue.Create(i),
                    long l => JsonValue.Create(l),
                    double d when double.IsFinite(d) => JsonValue.Create(d),
                    _ => throw new ArgumentException(string.Create(CultureInfo.InvariantCulture, $"process variable filter '{name}' must be a string, bool, int, long or finite double, not {value?.GetType().Name ?? "null"}"), nameof(ProcessVariables)),
                };
            }

            o["processVariables"] = pv;
        }

        if (IncludeExtensionProperties)
        {
            o["includeExtensionProperties"] = true;
        }

        o["deserializeValues"] = false;
        return o;
    }

    private static void Set(JsonObject o, string key, string? value)
    {
        if (value is not null)
        {
            o[key] = value;
        }
    }

    private static void SetArray(JsonObject o, string key, IReadOnlyCollection<string>? values)
    {
        if (values is not null)
        {
            o[key] = Array(values);
        }
    }

    private static JsonArray Array(IEnumerable<string> values)
    {
        var a = new JsonArray();
        foreach (var v in values)
        {
            a.Add(v);
        }

        return a;
    }
}
