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
using System.Reflection;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using DotNet.Testcontainers.Builders;
using DotNet.Testcontainers.Containers;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

/// <summary>
/// A real Operaton engine for the integration tests. <c>OPERATON_URL</c> (base URL of the engine's REST API) uses a running
/// engine; otherwise <c>OPERATON_VERSION</c> (the image tag) starts <c>operaton/operaton:&lt;version&gt;</c> with Testcontainers.
/// The test process is deployed once.
/// </summary>
public sealed class EngineFixture : IAsyncLifetime
{
    private IContainer? container;

    public string Url { get; private set; } = string.Empty;

    public HttpClient Http { get; } = new() { Timeout = TimeSpan.FromSeconds(60) };

    public async Task InitializeAsync()
    {
        var url = Environment.GetEnvironmentVariable("OPERATON_URL");
        if (!string.IsNullOrWhiteSpace(url))
        {
            Url = url.TrimEnd('/');
        }
        else
        {
            var version = Environment.GetEnvironmentVariable("OPERATON_VERSION");
            if (string.IsNullOrWhiteSpace(version))
            {
                throw new InvalidOperationException("integration tests need OPERATON_URL (a running engine) or OPERATON_VERSION (the operaton/operaton image tag to start)");
            }

            container = new ContainerBuilder($"operaton/operaton:{version}")
                .WithPortBinding(8080, true)
                .WithWaitStrategy(Wait.ForUnixContainer().UntilHttpRequestIsSucceeded(r => r.ForPort(8080).ForPath("/engine-rest/engine")))
                .Build();
            await container.StartAsync();
            Url = $"http://{container.Hostname}:{container.GetMappedPublicPort(8080)}/engine-rest";
        }

        await WaitUntilReadyAsync();
        await DeployAsync("dotnet-client-it.bpmn", "dotnet-client-it");
        await DeployAsync("fraud-check.bpmn", "fraud-check");
    }

    public async Task DisposeAsync()
    {
        Http.Dispose();
        if (container is not null)
        {
            await container.DisposeAsync();
        }
    }

    public async Task<JsonNode> GetAsync(string path)
    {
        using var response = await Http.GetAsync(Url + path);
        var text = await response.Content.ReadAsStringAsync();
        Assert.True(response.IsSuccessStatusCode, $"GET {path}: {(int)response.StatusCode} {text}");
        return JsonNode.Parse(text)!;
    }

    /// <summary>Starts the test process with a topic for its external task; returns the process instance id.</summary>
    public async Task<string> StartAsync(string topic, JsonObject? variables = null, string? businessKey = null)
    {
        var vars = variables ?? [];
        vars["topic"] = new JsonObject { ["value"] = topic, ["type"] = "String" };
        var body = new JsonObject { ["variables"] = vars };
        if (businessKey is not null)
        {
            body["businessKey"] = businessKey;
        }

        using var response = await Http.PostAsync(
            $"{Url}/process-definition/key/dotnet-client-it/start",
            new StringContent(body.ToJsonString(), System.Text.Encoding.UTF8, "application/json"));
        var text = await response.Content.ReadAsStringAsync();
        Assert.True(response.IsSuccessStatusCode, $"start: {(int)response.StatusCode} {text}");
        return JsonNode.Parse(text)!["id"]!.GetValue<string>();
    }

    /// <summary>Polls until <paramref name="check"/> returns a value, at most 60 s.</summary>
    public static async Task<T> UntilAsync<T>(string what, Func<Task<T?>> check)
        where T : class
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(60));
        try
        {
            while (true)
            {
                if (await check() is { } value)
                {
                    return value;
                }

                await Task.Delay(100, timeout.Token);
            }
        }
        catch (OperationCanceledException)
        {
            throw new TimeoutException($"timed out waiting for {what}");
        }
    }

    public async Task<string> EndActivityAsync(string instance) =>
        await UntilAsync("the process instance to end", async () =>
        {
            var ended = await GetAsync($"/history/activity-instance?processInstanceId={instance}&activityType=noneEndEvent&finished=true");
            return ended.AsArray().Count == 0 ? null : ended[0]!["activityId"]!.GetValue<string>();
        });

    public async Task<Variable> HistoryVariableAsync(string instance, string name)
    {
        var found = await GetAsync($"/history/variable-instance?processInstanceId={instance}&variableName={name}&deserializeValues=false");
        Assert.True(found.AsArray().Count == 1, $"expected exactly one historic variable {name}, found {found.AsArray().Count}");
        return Variable.FromEngine(found[0]);
    }

    public ExternalTaskClient NewClient(int maxTasks, int defaultRetries = 3) =>
        new(new ExternalTaskClientOptions
        {
            BaseUrl = new Uri(Url),
            MaxTasks = maxTasks,
            DefaultRetries = defaultRetries,
            AsyncResponseTimeout = TimeSpan.FromSeconds(5),
            RetryTimeout = TimeSpan.FromMilliseconds(100),
            ShutdownTimeout = TimeSpan.FromSeconds(30),
        });

    private async Task WaitUntilReadyAsync()
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(180));
        try
        {
            while (true)
            {
                try
                {
                    using var response = await Http.GetAsync(Url + "/engine", timeout.Token);
                    if (response.IsSuccessStatusCode)
                    {
                        return;
                    }
                }
                catch (HttpRequestException)
                {
                    // the engine is still starting: polled until the timeout
                }

                await Task.Delay(500, timeout.Token);
            }
        }
        catch (OperationCanceledException)
        {
            throw new TimeoutException($"the engine at {Url} did not become ready within 180 s");
        }
    }

    private async Task DeployAsync(string resource, string name)
    {
        await using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(resource)
            ?? throw new FileNotFoundException($"embedded resource {resource}");
        using var form = new MultipartFormDataContent
        {
            { new StringContent(name), "deployment-name" },
            { new StringContent("true"), "enable-duplicate-filtering" },
            { new StreamContent(stream), resource, resource },
        };
        using var response = await Http.PostAsync(Url + "/deployment/create", form);
        var text = await response.Content.ReadAsStringAsync();
        Assert.True(response.IsSuccessStatusCode, $"deployment: {(int)response.StatusCode} {text}");
    }
}

[CollectionDefinition("engine")]
public sealed class EngineCollection : ICollectionFixture<EngineFixture>
{
}
