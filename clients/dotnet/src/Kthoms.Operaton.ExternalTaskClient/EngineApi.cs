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
using System.Net.Http;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>The REST calls of the client: JSON over POST, authentication, per-request timeout, error mapping.</summary>
internal sealed class EngineApi(HttpClient http, ExternalTaskClientOptions options)
{
    private readonly Uri baseUrl = WithTrailingSlash(options.BaseUrl);

    internal async Task<JsonNode?> PostAsync(string path, JsonNode body, TimeSpan timeout, CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post, new Uri(baseUrl, path))
        {
            Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json"),
        };
        if (options.Authentication is { } auth)
        {
            request.Headers.Authorization = auth.Header();
        }

        request.Headers.Accept.ParseAdd("application/json");
        using var timeoutSource = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeoutSource.CancelAfter(timeout);
        try
        {
            using var response = await http.SendAsync(request, HttpCompletionOption.ResponseContentRead, timeoutSource.Token).ConfigureAwait(false);
            var text = await response.Content.ReadAsStringAsync(timeoutSource.Token).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                throw ToException(response.StatusCode, text, $"POST {path}");
            }

            return string.IsNullOrWhiteSpace(text) ? null : JsonNode.Parse(text);
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new TimeoutException($"POST {path} did not answer within {timeout}");
        }
    }

    internal async Task<IReadOnlyList<JsonObject>> FetchAndLockAsync(int maxTasks, IReadOnlyCollection<JsonObject> topics, CancellationToken cancellationToken)
    {
        var topicArray = new JsonArray();
        foreach (var t in topics)
        {
            topicArray.Add(t);
        }

        var body = new JsonObject
        {
            ["workerId"] = options.WorkerId,
            ["maxTasks"] = maxTasks,
            ["usePriority"] = options.UsePriority,
            ["topics"] = topicArray,
        };
        if (options.AsyncResponseTimeout > TimeSpan.Zero)
        {
            body["asyncResponseTimeout"] = (long)options.AsyncResponseTimeout.TotalMilliseconds;
        }

        var result = await PostAsync("external-task/fetchAndLock", body, options.RequestTimeout + options.AsyncResponseTimeout, cancellationToken).ConfigureAwait(false);
        if (result is not JsonArray array)
        {
            throw new InvalidOperationException("fetchAndLock did not answer with a JSON array");
        }

        var tasks = new List<JsonObject>(array.Count);
        foreach (var item in array)
        {
            tasks.Add(item as JsonObject ?? throw new InvalidOperationException("fetchAndLock answered with a task that is not a JSON object"));
        }

        return tasks;
    }

    private static EngineApiException ToException(HttpStatusCode status, string body, string request)
    {
        string? type = null;
        string? message = null;
        try
        {
            if (JsonNode.Parse(body) is JsonObject o)
            {
                type = o["type"]?.GetValue<string>();
                message = o["message"]?.GetValue<string>();
            }
        }
        catch (Exception e) when (e is JsonException or InvalidOperationException or FormatException)
        {
            message = body.Length > 500 ? body[..500] : body; // not the engine's error body: keep the raw text
        }

        return new EngineApiException(status, type, message, request);
    }

    private static Uri WithTrailingSlash(Uri uri) =>
        uri.AbsoluteUri.EndsWith('/') ? uri : new Uri(uri.AbsoluteUri + "/");
}
