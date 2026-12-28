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

using System.Net;
using System.Text;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>One request as the stub received it.</summary>
public sealed record Recorded(string Method, string RawUrl, IReadOnlyDictionary<string, string> Headers, byte[] Body)
{
    public string BodyText => Encoding.UTF8.GetString(Body);

    public string Path => RawUrl.Split('?', 2)[0];

    public string Query => RawUrl.Contains('?', StringComparison.Ordinal) ? RawUrl.Split('?', 2)[1] : string.Empty;

    public string? Header(string name) => Headers.TryGetValue(name, out var value) ? value : null;
}

/// <summary>What the stub answers.</summary>
public sealed record Reply(int Status = 200, byte[]? Body = null, string ContentType = "application/json", IReadOnlyDictionary<string, string>? Headers = null, TimeSpan? Delay = null)
{
    public static Reply Json(string json, int status = 200) => new(status, Encoding.UTF8.GetBytes(json));

    public static Reply Text(string text, string contentType = "text/plain", int status = 200) => new(status, Encoding.UTF8.GetBytes(text), contentType);
}

/// <summary>A local HTTP server on a free port that records what it gets and answers what the test says.</summary>
public sealed class StubServer : IDisposable
{
    private readonly HttpListener listener = new();
    private readonly CancellationTokenSource stop = new();
    private readonly List<Recorded> requests = new();
    private readonly Task loop;

    public StubServer(Func<Recorded, Reply>? handler = null)
    {
        Handler = handler ?? (_ => Reply.Json("{}"));
        var probe = new System.Net.Sockets.TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var port = ((IPEndPoint)probe.LocalEndpoint).Port;
        probe.Stop();
        Origin = "http://127.0.0.1:" + port;
        listener.Prefixes.Add(Origin + "/");
        listener.Start();
        loop = Task.Run(Loop);
    }

    public Func<Recorded, Reply> Handler { get; set; }

    /// <summary>http://127.0.0.1:port</summary>
    public string Origin { get; }

    /// <summary>The base URL of the client under test.</summary>
    public string BaseUrl => Origin + "/engine-rest";

    public IReadOnlyList<Recorded> Requests
    {
        get
        {
            lock (requests)
            {
                return requests.ToList();
            }
        }
    }

    public void Dispose()
    {
        stop.Cancel();
        listener.Close();
        try
        {
            loop.Wait(TimeSpan.FromSeconds(5));
        }
        catch (AggregateException)
        {
            // the loop ends with the listener's ObjectDisposedException or HttpListenerException: that is how it stops
        }
    }

    private static async Task<byte[]> ReadAll(Stream stream)
    {
        using var memory = new MemoryStream();
        await stream.CopyToAsync(memory).ConfigureAwait(false);
        return memory.ToArray();
    }

    private async Task Loop()
    {
        while (!stop.IsCancellationRequested)
        {
            HttpListenerContext context;
            try
            {
                context = await listener.GetContextAsync().ConfigureAwait(false);
            }
            catch (Exception e) when (e is HttpListenerException or ObjectDisposedException)
            {
                return;
            }

            _ = Task.Run(() => Serve(context));
        }
    }

    private async Task Serve(HttpListenerContext context)
    {
        try
        {
            var request = context.Request;
            var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (var key in request.Headers.AllKeys)
            {
                headers[key!] = request.Headers[key]!;
            }

            var recorded = new Recorded(request.HttpMethod, request.RawUrl!, headers, await ReadAll(request.InputStream).ConfigureAwait(false));
            lock (requests)
            {
                requests.Add(recorded);
            }

            var reply = Handler(recorded);
            if (reply.Delay is { } delay)
            {
                await Task.Delay(delay, stop.Token).ConfigureAwait(false);
            }

            var response = context.Response;
            response.StatusCode = reply.Status;
            response.ContentType = reply.ContentType;
            foreach (var header in reply.Headers ?? new Dictionary<string, string>())
            {
                response.AddHeader(header.Key, header.Value);
            }

            var body = reply.Body ?? Array.Empty<byte>();
            response.ContentLength64 = body.Length;
            await response.OutputStream.WriteAsync(body).ConfigureAwait(false);
            response.Close();
        }
        catch (OperationCanceledException)
        {
            context.Response.Abort();
        }
        catch (Exception e) when (e is HttpListenerException or ObjectDisposedException or IOException)
        {
            // the client went away (a timeout test): nothing to answer
        }
    }
}
