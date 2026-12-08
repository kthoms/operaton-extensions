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
using System.Net.Http;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Kthoms.Operaton.ExternalTaskClient.Examples.FraudCheck;
using Microsoft.Extensions.Logging.Abstractions;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

/// <summary>The example worker: its scoring, and its model run end to end.</summary>
public class FraudAssessmentTests
{
    [Theory]
    [InlineData(120.50, "DE", 0)]
    [InlineData(1_000.0, "DE", 0)]
    [InlineData(1_000.01, "DE", 20)]
    [InlineData(10_000.0, "DE", 20)]
    [InlineData(10_000.01, "DE", 50)]
    [InlineData(500.0, "KP", 40)]
    [InlineData(25_000.0, "KP", 90)]
    public void The_score_adds_the_amount_and_the_country_risk(double amount, string country, int expected) =>
        Assert.Equal(expected, FraudAssessment.RiskScore(amount, country));

    [Fact]
    public async Task A_transaction_without_an_amount_throws_instead_of_getting_a_default_score()
    {
        var engine = new FakeEngine();
        engine.EnqueueTasks(FakeEngine.TaskJson("t1", "fraud-check", """{"country":{"type":"String","value":"DE"}}"""));
        await using var client = new ExternalTaskClient(
            new ExternalTaskClientOptions { BaseUrl = new Uri("http://engine.test/engine-rest"), AsyncResponseTimeout = TimeSpan.FromSeconds(1) },
            httpClient: engine.Client());
        client.Subscribe(FraudAssessment.Topic, (t, s, ct) => FraudAssessment.HandleAsync(t, s, NullLogger.Instance, ct));
        client.Start();

        var failure = await engine.WaitForPathAsync("/external-task/t1/failure");
        await client.StopAsync();
        Assert.Contains("amount", failure.Body["errorMessage"]!.GetValue<string>(), StringComparison.Ordinal);
    }
}

[Collection("engine")]
[Trait("Category", "Integration")]
public class FraudCheckExampleTests(EngineFixture engine)
{
    private static JsonObject Transaction(double? amount, string country)
    {
        var vars = new JsonObject { ["country"] = new JsonObject { ["value"] = country, ["type"] = "String" } };
        if (amount is { } a)
        {
            vars["amount"] = new JsonObject { ["value"] = a, ["type"] = "Double" };
        }

        return vars;
    }

    [Fact]
    public async Task The_example_approves_blocks_and_fails_transactions()
    {
        async Task<string> StartAsync(string key, JsonObject vars)
        {
            using var response = await engine.Http.PostAsync(
                $"{engine.Url}/process-definition/key/fraud-check/start",
                new StringContent(new JsonObject { ["businessKey"] = key, ["variables"] = vars }.ToJsonString(), System.Text.Encoding.UTF8, "application/json"));
            var text = await response.Content.ReadAsStringAsync();
            Assert.True(response.IsSuccessStatusCode, text);
            return JsonNode.Parse(text)!["id"]!.GetValue<string>();
        }

        var run = Guid.NewGuid().ToString("N")[..6];
        var approved = await StartAsync($"TX-1001-{run}", Transaction(120.50, "DE"));
        var blocked = await StartAsync($"TX-1002-{run}", Transaction(25_000.0, "KP"));
        var malformed = await StartAsync($"TX-1003-{run}", Transaction(null, "DE"));

        await using var client = new ExternalTaskClient(new ExternalTaskClientOptions
        {
            BaseUrl = new Uri(engine.Url),
            AsyncResponseTimeout = TimeSpan.FromSeconds(5),
            DefaultRetries = 1, // the malformed transaction ends in an incident at once
        });
        client.Subscribe(
            FraudAssessment.Topic,
            (task, service, ct) => FraudAssessment.HandleAsync(task, service, NullLogger.Instance, ct),
            new SubscriptionOptions { Variables = ["amount", "country"], ProcessDefinitionKey = "fraud-check" });
        client.Start();

        Assert.Equal("transactionApproved", await engine.EndActivityAsync(approved));
        Assert.Equal(0, (await engine.HistoryVariableAsync(approved, "riskScore")).AsInt());
        Assert.Equal("approved", (await engine.HistoryVariableAsync(approved, "decision")).AsString());

        Assert.Equal("transactionBlocked", await engine.EndActivityAsync(blocked));
        Assert.Equal(90, (await engine.HistoryVariableAsync(blocked, "riskScore")).AsInt());

        var incident = await EngineFixture.UntilAsync("the incident of the malformed transaction", async () =>
        {
            var incidents = await engine.GetAsync($"/incident?processInstanceId={malformed}");
            return incidents.AsArray().Count == 0 ? null : incidents[0];
        });
        Assert.Contains("amount", incident["incidentMessage"]!.GetValue<string>(), StringComparison.Ordinal);
        await client.StopAsync();
    }
}
