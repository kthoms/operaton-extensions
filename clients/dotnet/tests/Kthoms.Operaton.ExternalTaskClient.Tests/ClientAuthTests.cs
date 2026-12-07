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
using System.Net;
using System.Threading.Tasks;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

public class ClientAuthTests
{
    private const string Password = "s3cr3t-pa55w0rd";
    private const string Token = "tok-9f8e7d6c5b4a";

    [Fact]
    public void Secrets_never_appear_in_ToString_or_string_interpolation()
    {
        var basic = ClientAuth.Basic("demo", Password);
        var bearer = ClientAuth.Bearer(Token);

        foreach (var text in new[] { basic.ToString(), $"{basic}", bearer.ToString(), $"{bearer}" })
        {
            Assert.DoesNotContain(Password, text, StringComparison.Ordinal);
            Assert.DoesNotContain(Token, text, StringComparison.Ordinal);
        }

        Assert.Equal("Basic(demo, ***)", basic.ToString());
        Assert.Equal("Bearer(***)", bearer.ToString());
    }

    [Fact]
    public void Secrets_do_not_appear_in_the_options_text_either()
    {
        var options = new ExternalTaskClientOptions { BaseUrl = new Uri("http://engine.test/engine-rest"), Authentication = ClientAuth.Basic("demo", Password) };
        Assert.DoesNotContain(Password, options.ToString(), StringComparison.Ordinal);
        Assert.DoesNotContain(Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes("demo:" + Password)), options.ToString(), StringComparison.Ordinal);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task An_engine_rejection_exception_does_not_carry_the_credentials(bool basic)
    {
        var engine = new FakeEngine();
        engine.Fail("/external-task/t1/complete", HttpStatusCode.Unauthorized);
        var options = new ExternalTaskClientOptions
        {
            BaseUrl = new Uri("http://engine.test/engine-rest"),
            Authentication = basic ? ClientAuth.Basic("demo", Password) : ClientAuth.Bearer(Token),
        };
        await using var client = new ExternalTaskClient(options, httpClient: engine.Client());
        var task = ExternalTask.FromEngine(System.Text.Json.Nodes.JsonNode.Parse(FakeEngine.TaskJson("t1", "topic-a"))!.AsObject());

        var e = await Assert.ThrowsAsync<EngineApiException>(() => client.TaskService(task).CompleteAsync());

        var text = e.ToString();
        Assert.DoesNotContain(Password, text, StringComparison.Ordinal);
        Assert.DoesNotContain(Token, text, StringComparison.Ordinal);
        Assert.DoesNotContain(Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes("demo:" + Password)), text, StringComparison.Ordinal);
    }
}
