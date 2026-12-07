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
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

public class OptionsTests
{
    private static readonly Uri Url = new("http://localhost:8080/engine-rest");

    [Fact]
    public void Defaults_are_valid_and_the_worker_id_is_unique()
    {
        var a = new ExternalTaskClientOptions { BaseUrl = Url };
        var b = new ExternalTaskClientOptions { BaseUrl = Url };
        a.Validate();
        Assert.NotEqual(a.WorkerId, b.WorkerId);
        Assert.Equal(10, a.MaxTasks);
        Assert.Equal(TimeSpan.FromSeconds(30), a.AsyncResponseTimeout);
    }

    [Theory]
    [InlineData(0)]
    [InlineData(-1)]
    [InlineData(10001)]
    public void MaxTasks_outside_its_range_is_rejected(int maxTasks)
    {
        var options = new ExternalTaskClientOptions { BaseUrl = Url, MaxTasks = maxTasks };
        Assert.Throws<ArgumentOutOfRangeException>(options.Validate);
    }

    [Fact]
    public void Invalid_configuration_fails_loudly()
    {
        Assert.Throws<ArgumentException>(() => new ExternalTaskClientOptions { BaseUrl = new Uri("ftp://engine/") }.Validate());
        Assert.Throws<ArgumentException>(() => new ExternalTaskClientOptions { BaseUrl = new Uri("/relative", UriKind.Relative) }.Validate());
        Assert.Throws<ArgumentException>(() => new ExternalTaskClientOptions { BaseUrl = Url, WorkerId = " " }.Validate());
        Assert.Throws<ArgumentOutOfRangeException>(() => new ExternalTaskClientOptions { BaseUrl = Url, LockDuration = TimeSpan.Zero }.Validate());
        Assert.Throws<ArgumentOutOfRangeException>(() => new ExternalTaskClientOptions { BaseUrl = Url, DefaultRetries = 0 }.Validate());
        Assert.Throws<ArgumentOutOfRangeException>(() => new ExternalTaskClientOptions { BaseUrl = Url, AsyncResponseTimeout = TimeSpan.FromSeconds(-1) }.Validate());
        Assert.Throws<ArgumentOutOfRangeException>(() => new ExternalTaskClientOptions { BaseUrl = Url, Backoff = new BackoffOptions { Factor = 0.5 } }.Validate());
        Assert.Throws<ArgumentOutOfRangeException>(() => new ExternalTaskClientOptions { BaseUrl = Url, Backoff = new BackoffOptions { Initial = TimeSpan.FromSeconds(5), Max = TimeSpan.FromSeconds(1) } }.Validate());
    }

    [Fact]
    public void Backoff_grows_by_the_factor_up_to_the_maximum()
    {
        var b = new BackoffOptions { Initial = TimeSpan.FromMilliseconds(500), Max = TimeSpan.FromSeconds(3), Factor = 2 };
        Assert.Equal(TimeSpan.FromMilliseconds(500), b.DelayAfter(1));
        Assert.Equal(TimeSpan.FromMilliseconds(1000), b.DelayAfter(2));
        Assert.Equal(TimeSpan.FromMilliseconds(2000), b.DelayAfter(3));
        Assert.Equal(TimeSpan.FromSeconds(3), b.DelayAfter(4));
        Assert.Equal(TimeSpan.FromSeconds(3), b.DelayAfter(500));
    }

    [Fact]
    public void Secrets_are_redacted_in_the_text_form()
    {
        Assert.DoesNotContain("s3cret", ClientAuth.Basic("demo", "s3cret").ToString(), StringComparison.Ordinal);
        Assert.DoesNotContain("tok-123", ClientAuth.Bearer("tok-123").ToString(), StringComparison.Ordinal);
        Assert.Throws<ArgumentException>(() => ClientAuth.Basic("a:b", "x"));
        Assert.Throws<ArgumentException>(() => ClientAuth.Bearer(" "));
    }

    [Fact]
    public void Subscription_options_become_the_engines_topic_filters()
    {
        var options = new SubscriptionOptions
        {
            LockDuration = TimeSpan.FromSeconds(90),
            Variables = ["amount", "country"],
            LocalVariables = true,
            BusinessKey = "BK-1",
            ProcessDefinitionId = "def:1",
            ProcessDefinitionIds = ["def:1", "def:2"],
            ProcessDefinitionKey = "fraud-check",
            ProcessDefinitionKeys = ["fraud-check", "other"],
            ProcessDefinitionVersionTag = "v1",
            TenantIds = ["t1"],
            WithoutTenantId = true,
            ProcessVariables = new Dictionary<string, object> { ["tier"] = "gold", ["vip"] = true, ["n"] = 3, ["big"] = 5_000_000_000L, ["ratio"] = 0.5 },
            IncludeExtensionProperties = true,
        };
        var json = options.ToTopicJson("fraud-check", TimeSpan.FromSeconds(30));

        Assert.Equal("fraud-check", json["topicName"]!.GetValue<string>());
        Assert.Equal(90_000, json["lockDuration"]!.GetValue<long>());
        Assert.Equal(["amount", "country"], json["variables"]!.AsArray().Select(n => n!.GetValue<string>()));
        Assert.True(json["localVariables"]!.GetValue<bool>());
        Assert.Equal("BK-1", json["businessKey"]!.GetValue<string>());
        Assert.Equal("def:1", json["processDefinitionId"]!.GetValue<string>());
        Assert.Equal(2, json["processDefinitionIdIn"]!.AsArray().Count);
        Assert.Equal("fraud-check", json["processDefinitionKey"]!.GetValue<string>());
        Assert.Equal(2, json["processDefinitionKeyIn"]!.AsArray().Count);
        Assert.Equal("v1", json["processDefinitionVersionTag"]!.GetValue<string>());
        Assert.Equal("t1", json["tenantIdIn"]![0]!.GetValue<string>());
        Assert.True(json["withoutTenantId"]!.GetValue<bool>());
        Assert.Equal("gold", json["processVariables"]!["tier"]!.GetValue<string>());
        Assert.True(json["processVariables"]!["vip"]!.GetValue<bool>());
        Assert.Equal(5_000_000_000L, json["processVariables"]!["big"]!.GetValue<long>());
        Assert.True(json["includeExtensionProperties"]!.GetValue<bool>());
        Assert.False(json["deserializeValues"]!.GetValue<bool>());
    }

    [Fact]
    public void Unset_filters_are_absent_and_the_default_lock_duration_applies()
    {
        var json = new SubscriptionOptions().ToTopicJson("t", TimeSpan.FromSeconds(30));
        Assert.Equal(30_000, json["lockDuration"]!.GetValue<long>());
        Assert.Null(json["variables"]);
        Assert.Null(json["businessKey"]);
        Assert.Null(json["processVariables"]);
    }

    [Fact]
    public void A_filter_value_of_an_unsupported_type_is_rejected()
    {
        var options = new SubscriptionOptions { ProcessVariables = new Dictionary<string, object> { ["x"] = new object() } };
        Assert.Throws<ArgumentException>(() => options.ToTopicJson("t", TimeSpan.FromSeconds(1)));
        Assert.Throws<ArgumentOutOfRangeException>(() => new SubscriptionOptions { LockDuration = TimeSpan.Zero }.ToTopicJson("t", TimeSpan.FromSeconds(1)));
    }
}
