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
using System.Net.Sockets;
using Kthoms.Operaton.RestClient.Api;
using Xunit;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>Every header setting, the user agent included, is checked before anything is sent.</summary>
public sealed class HeaderSettingsTests
{
    public static TheoryData<string> BadNames => new()
    {
        "X/Key", "X[Key]", "X@Key", "X,Key", "X=Key", "X Key", "X:Key", "X(Key)", "X;Key", "X\"Key", "X{Key}", "X<Key>", "X\\Key", "X?Key", "Ünï", "X\tKey", string.Empty,
    };

    // the platform keeps these for the content or for an answer and would drop them from a request
    public static TheoryData<string> DroppedNames => new() { "Expires", "Last-Modified", "Allow", "Content-Language", "Content-Encoding" };

    /// <summary>A server that only counts connections and the bytes they carry: a refused call must not reach it.</summary>
    private sealed class RawServer : IDisposable
    {
        private readonly TcpListener listener = new(IPAddress.Loopback, 0);
        private int connections;

        public RawServer()
        {
            listener.Start();
            _ = Task.Run(async () =>
            {
                try
                {
                    while (true)
                    {
                        using var accepted = await listener.AcceptTcpClientAsync();
                        Interlocked.Increment(ref connections);
                    }
                }
                catch (Exception e) when (e is ObjectDisposedException or SocketException or InvalidOperationException)
                {
                    // the listener is stopped by Dispose
                }
            });
        }

        public string BaseUrl => "http://127.0.0.1:" + ((IPEndPoint)listener.LocalEndpoint).Port;

        public int Connections => Volatile.Read(ref connections);

        public void Dispose() => listener.Stop();
    }

    [Theory]
    [MemberData(nameof(BadNames))]
    public void ABadHeaderNameInTheOptionsIsRefusedWhenTheClientIsCreated(string name)
    {
        var e = Assert.Throws<ArgumentException>(() => new OperatonClient(new OperatonClientOptions
        {
            BaseUrl = "http://127.0.0.1:1",
            Headers = { [name] = "v" },
        }));
        Assert.Contains("header name", e.Message, StringComparison.Ordinal);
    }

    [Theory]
    [MemberData(nameof(BadNames))]
    public async Task ABadHeaderNameInTheConfigurationIsRefusedBeforeAnythingIsSent(string name)
    {
        using var server = new RawServer();
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(5) });
        client.Configuration.DefaultHeaders[name] = "v";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(0, server.Connections);
    }

    [Theory]
    [MemberData(nameof(DroppedNames))]
    public async Task AHeaderThePlatformWouldDropIsRefusedByNameNeverLostSilently(string name)
    {
        using var server = new RawServer();
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(5) });
        client.Configuration.DefaultHeaders[name] = "v";
        var e = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Contains(name, e.Message, StringComparison.Ordinal);
        Assert.Equal(0, server.Connections);
    }

    [Theory]
    [InlineData("app/1\r\nX-Injected: 1")]
    [InlineData("app/1\nX-Injected: 1")]
    [InlineData("app/1\0")]
    public async Task AUserAgentWithALineBreakIsRefusedBeforeAnythingIsSent(string userAgent)
    {
        using var server = new RawServer();
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(5) });
        client.Configuration.UserAgent = userAgent;
        var e = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Contains("User-Agent", e.Message, StringComparison.Ordinal);
        Assert.DoesNotContain("Injected", e.Message, StringComparison.Ordinal);
        Assert.Equal(0, server.Connections);
    }

    [Fact]
    public async Task AValueWithALineBreakInTheConfigurationIsRefusedBeforeAnythingIsSent()
    {
        using var server = new RawServer();
        using var client = new OperatonClient(new OperatonClientOptions { BaseUrl = server.BaseUrl, Timeout = TimeSpan.FromSeconds(5) });
        client.Configuration.DefaultHeaders["X-Ok"] = "a\r\nGET /evil HTTP/1.1";
        await Assert.ThrowsAsync<ArgumentException>(() => client.Api<IVersionApi>().GetRestAPIVersionAsync());
        Assert.Equal(0, server.Connections);
    }

    [Theory]
    [InlineData("X-Key")]
    [InlineData("X.Key")]
    [InlineData("X_Key")]
    [InlineData("X~Key")]
    [InlineData("X*Key")]
    [InlineData("X+Key")]
    [InlineData("X!Key#$%&^`|")]
    public async Task AnyTokenIsAcceptedAsAHeaderName(string name)
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, o => o.Headers[name] = "v");
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.Equal("v", stub.Requests.Single().Header(name));
    }

    [Fact]
    public async Task AHeaderThatWorksIsNotRefusedConnectionCloseIsSentAndTheConnectionEnds()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"version":"x"}"""));
        using var client = Helpers.Client(stub, o => o.Headers["Connection"] = "close");
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        await client.Api<IVersionApi>().GetRestAPIVersionAsync();
        Assert.All(stub.Requests, r => Assert.Equal("close", r.Header("Connection")));
        Assert.Equal(2, stub.Requests.Count);
    }
}
