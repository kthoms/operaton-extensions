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
using System.Net;
using System.Net.Http;
using System.Text;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

/// <summary>An in-memory stand-in for the engine's REST API (the transport, not engine behavior): records requests and answers fetch-and-lock from a queue.</summary>
internal sealed class FakeEngine : HttpMessageHandler
{
    private readonly object gate = new();
    private readonly List<Recorded> requests = [];
    private readonly Queue<Func<HttpResponseMessage>> fetchAnswers = new();
    private readonly Queue<string> backlog = new();
    private readonly SemaphoreSlim signal = new(0);
    private readonly Dictionary<string, HttpStatusCode> failing = [];

    internal sealed record Recorded(string Path, JsonObject Body, string? Authorization);

    public IReadOnlyList<Recorded> Requests
    {
        get
        {
            lock (gate)
            {
                return requests.ToList();
            }
        }
    }

    public HttpClient Client() => new(this) { Timeout = Timeout.InfiniteTimeSpan };

    public void EnqueueTasks(params string[] taskJson) =>
        Enqueue(() => Json(HttpStatusCode.OK, "[" + string.Join(",", taskJson) + "]"));

    /// <summary>
    /// Tasks the engine hands out like the real one: each fetch-and-lock gets at most the <c>maxTasks</c> it asked for, in order, and
    /// the rest stay locked up in the engine for a later fetch. Used when no scripted answer (<see cref="EnqueueTasks"/>) is queued.
    /// </summary>
    public void EnqueueBacklog(params string[] taskJson)
    {
        lock (gate)
        {
            foreach (var task in taskJson)
            {
                backlog.Enqueue(task);
            }
        }
    }

    public void EnqueueFetchError(HttpStatusCode status) => Enqueue(() => Json(status, """{"type":"RestException","message":"boom"}"""));

    /// <summary>Answers the next fetch-and-lock with a 200 and <paramref name="body"/> verbatim (a malformed answer).</summary>
    public void EnqueueFetchRaw(string body) => Enqueue(() => Json(HttpStatusCode.OK, body));

    /// <summary>Answers requests to <paramref name="pathSuffix"/> with <paramref name="status"/>.</summary>
    public void Fail(string pathSuffix, HttpStatusCode status)
    {
        lock (gate)
        {
            failing[pathSuffix] = status;
        }
    }

    public static string TaskJson(string id, string topic, string? variables = null, int? retries = null) =>
        $$"""{"id":"{{id}}","topicName":"{{topic}}","workerId":"w","processInstanceId":"pi-{{id}}","retries":{{(retries?.ToString() ?? "null")}},"priority":0,"variables":{{variables ?? "{}"}}}""";

    /// <summary>Waits (bounded) until a request matching <paramref name="predicate"/> was made.</summary>
    public async Task<Recorded> WaitForAsync(Func<Recorded, bool> predicate, string what)
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(20));
        try
        {
            while (true)
            {
                var match = Requests.FirstOrDefault(predicate);
                if (match is not null)
                {
                    return match;
                }

                await signal.WaitAsync(timeout.Token);
            }
        }
        catch (OperationCanceledException)
        {
            throw new TimeoutException($"timed out waiting for {what}; requests so far: {string.Join(", ", Requests.Select(r => r.Path))}");
        }
    }

    public Task<Recorded> WaitForPathAsync(string pathSuffix) =>
        WaitForAsync(r => r.Path.EndsWith(pathSuffix, StringComparison.Ordinal), pathSuffix);

    protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
    {
        var path = request.RequestUri!.AbsolutePath;
        var text = await request.Content!.ReadAsStringAsync(cancellationToken);
        var recorded = new Recorded(path, (JsonObject)JsonNode.Parse(text)!, request.Headers.Authorization?.ToString());
        Func<HttpResponseMessage>? answer = null;
        HttpStatusCode? failWith = null;
        lock (gate)
        {
            requests.Add(recorded);
            if (path.EndsWith("/fetchAndLock", StringComparison.Ordinal))
            {
                if (fetchAnswers.Count > 0)
                {
                    answer = fetchAnswers.Dequeue();
                }
                else if (backlog.Count > 0)
                {
                    var take = Math.Min(backlog.Count, recorded.Body["maxTasks"]!.GetValue<int>());
                    var batch = Enumerable.Range(0, take).Select(_ => backlog.Dequeue()).ToArray();
                    answer = () => Json(HttpStatusCode.OK, "[" + string.Join(",", batch) + "]");
                }
            }
            else
            {
                failWith = failing.FirstOrDefault(f => path.EndsWith(f.Key, StringComparison.Ordinal)) is { Key: not null } f ? f.Value : null;
            }
        }

        signal.Release();
        if (path.EndsWith("/fetchAndLock", StringComparison.Ordinal))
        {
            if (answer is not null)
            {
                return answer();
            }

            // nothing to hand out: a long poll that ends empty
            await Task.Delay(TimeSpan.FromMilliseconds(20), cancellationToken);
            return Json(HttpStatusCode.OK, "[]");
        }

        return failWith is { } status
            ? Json(status, """{"type":"InvalidRequestException","message":"rejected"}""")
            : new HttpResponseMessage(HttpStatusCode.NoContent);
    }

    private void Enqueue(Func<HttpResponseMessage> answer)
    {
        lock (gate)
        {
            fetchAnswers.Enqueue(answer);
        }
    }

    private static HttpResponseMessage Json(HttpStatusCode status, string body) =>
        new(status) { Content = new StringContent(body, Encoding.UTF8, "application/json") };
}
