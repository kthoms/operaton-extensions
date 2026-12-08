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
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Reflection;
using System.Text;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Kthoms.Operaton.ExternalTaskClient;
using Kthoms.Operaton.ExternalTaskClient.Examples.FraudCheck;
using Microsoft.Extensions.Logging;

// dotnet run --project example/FraudCheck -- deploy   deploys the model and starts two transactions
// dotnet run --project example/FraudCheck -- worker   processes them until Ctrl-C
var baseUrl = Environment.GetEnvironmentVariable("OPERATON_URL") ?? "http://localhost:8080/engine-rest";
var user = Environment.GetEnvironmentVariable("OPERATON_USER") ?? "demo";
var password = Environment.GetEnvironmentVariable("OPERATON_PASSWORD") ?? "demo";
ClientAuth? auth = user.Length == 0 ? null : ClientAuth.Basic(user, password);

using var loggerFactory = LoggerFactory.Create(b => b.AddSimpleConsole(o => o.SingleLine = true).SetMinimumLevel(LogLevel.Information));
var logger = loggerFactory.CreateLogger("fraud-check");

switch (args)
{
    case ["deploy"]:
        await DeployAndStartAsync();
        return 0;
    case ["worker"]:
        await RunWorkerAsync();
        return 0;
    default:
        Console.Error.WriteLine("usage: FraudCheck deploy | worker (OPERATON_URL, OPERATON_USER, OPERATON_PASSWORD)");
        return 2;
}

async Task RunWorkerAsync()
{
    await using var client = new ExternalTaskClient(
        new ExternalTaskClientOptions { BaseUrl = new Uri(baseUrl), Authentication = auth },
        logger);
    client.Subscribe(
        FraudAssessment.Topic,
        (task, service, ct) => FraudAssessment.HandleAsync(task, service, logger, ct),
        new SubscriptionOptions { Variables = ["amount", "country"], ProcessDefinitionKey = "fraud-check" });

    using var stop = new CancellationTokenSource();
    Console.CancelKeyPress += (_, e) =>
    {
        e.Cancel = true; // finish the tasks in flight instead of dying
        stop.Cancel();
    };
    logger.LogInformation("worker {WorkerId} polling {Url}; Ctrl-C to stop", client.WorkerId, baseUrl);
    await client.RunAsync(stop.Token);
}

async Task DeployAndStartAsync()
{
    using var http = new HttpClient { BaseAddress = new Uri(baseUrl.TrimEnd('/') + "/") };
    if (auth is not null)
    {
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes($"{user}:{password}")));
    }

    await using var model = Assembly.GetExecutingAssembly().GetManifestResourceStream("fraud-check.bpmn")
        ?? throw new FileNotFoundException("embedded resource fraud-check.bpmn");
    using var form = new MultipartFormDataContent
    {
        { new StringContent("fraud-check"), "deployment-name" },
        { new StringContent("true"), "enable-duplicate-filtering" },
        { new StreamContent(model), "fraud-check.bpmn", "fraud-check.bpmn" },
    };
    (await http.PostAsync("deployment/create", form)).EnsureSuccessStatusCode();
    logger.LogInformation("deployed fraud-check.bpmn");

    await StartAsync("TX-1001", 120.50, "DE");
    await StartAsync("TX-1002", 25_000.0, "KP");

    async Task StartAsync(string businessKey, double amount, string country)
    {
        var body = new JsonObject
        {
            ["businessKey"] = businessKey,
            ["variables"] = new JsonObject
            {
                ["amount"] = new JsonObject { ["value"] = amount, ["type"] = "Double" },
                ["country"] = new JsonObject { ["value"] = country, ["type"] = "String" },
            },
        };
        using var response = await http.PostAsync("process-definition/key/fraud-check/start", new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json"));
        response.EnsureSuccessStatusCode();
        logger.LogInformation("started {BusinessKey}", businessKey);
    }
}
