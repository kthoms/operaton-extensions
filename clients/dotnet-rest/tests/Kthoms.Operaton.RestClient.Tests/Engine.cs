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

using System.Net.Http.Headers;
using System.Reflection;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>The engine under test (OPERATON_URL, OPERATON_VERSION) and what the integration tests deploy to it.</summary>
public static class Engine
{
    public static string Url { get; } = Required("OPERATON_URL").TrimEnd('/');

    /// <summary>The tag of the image the engine runs: <c>GET /version</c> must answer it.</summary>
    public static string Version { get; } = Required("OPERATON_VERSION");

    public static OperatonClient Client { get; } = StartedClient();

    /// <summary>
    /// The image's invoice demo starts its process instances after <c>/engine</c> already answers, and moves the engine's clock back by days
    /// while it does. A test that compares engine times needs it done, so the tests wait once until the number of historic
    /// <c>invoice</c> instances is above 0 and unchanged for 3 seconds (at most 180 s, then an error). Set
    /// <c>OPERATON_WAIT_FOR_DEMO=false</c> for an engine without the demo (no invoice process: the wait would run into its limit).
    /// </summary>
    public const string WaitForDemoVariable = "OPERATON_WAIT_FOR_DEMO";

    private static OperatonClient StartedClient()
    {
        var client = new OperatonClient(new OperatonClientOptions { BaseUrl = Url, Timeout = TimeSpan.FromSeconds(30) });
        if (string.Equals(Environment.GetEnvironmentVariable(WaitForDemoVariable), "false", StringComparison.OrdinalIgnoreCase))
        {
            return client;
        }

        var history = client.Api<Kthoms.Operaton.RestClient.Api.IHistoricProcessInstanceApi>();
        var deadline = DateTime.UtcNow.AddSeconds(180);
        long? last = null;
        var stableSince = DateTime.UtcNow;
        for (; ; )
        {
            var count = history.GetHistoricProcessInstancesCountAsync(processDefinitionKey: "invoice").GetAwaiter().GetResult().Count;
            if (count != last)
            {
                last = count;
                stableSince = DateTime.UtcNow;
            }

            if (count > 0 && DateTime.UtcNow - stableSince >= TimeSpan.FromSeconds(3))
            {
                return client;
            }

            if (DateTime.UtcNow > deadline)
            {
                throw new TimeoutException(
                    "the invoice demo of the engine image did not finish starting within 180 s (historic invoice instances: " + count
                    + "); set " + WaitForDemoVariable + "=false for an engine without the demo");
            }

            Thread.Sleep(500);
        }
    }

    /// <summary>A 1x1 PNG: a deployed image with the name of a process is that process definition's diagram.</summary>
    public static readonly byte[] Png = Convert.FromBase64String("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");

    /// <summary>Bytes that are no valid UTF-8 and contain NUL: nothing that treats them as text keeps them.</summary>
    public static readonly byte[] Binary = { 0x00, 0xff, 0xfe, 0x80, 0xc3, 0x28, 0x0d, 0x0a, 0x7f, 0x00 };

    private static string Required(string name)
    {
        var value = Environment.GetEnvironmentVariable(name);
        return string.IsNullOrEmpty(value)
            ? throw new InvalidOperationException(name + " is not set: the integration tests need a running engine (see README, Development)")
            : value;
    }

    public static string Unique(string prefix) => prefix + "-" + Guid.NewGuid().ToString("N")[..8];

    /// <summary>Polls until the function returns something, or fails naming what was waited for.</summary>
    public static async Task<T> Until<T>(string what, Func<Task<T?>> poll, int timeoutMs = 30_000)
        where T : class
    {
        var deadline = DateTime.UtcNow.AddMilliseconds(timeoutMs);
        for (; ; )
        {
            var value = await poll();
            if (value is not null)
            {
                return value;
            }

            if (DateTime.UtcNow > deadline)
            {
                throw new TimeoutException("timed out after " + timeoutMs + " ms waiting for " + what);
            }

            await Task.Delay(100);
        }
    }

    /// <summary>One user task, then one external task.</summary>
    public static string OrderProcess(string key, string topic) => $"""
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                          xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                          targetNamespace="http://example.org/sdk-it">
          <bpmn:process id="{key}" name="Order with umlaut: Bestellung für Müller" isExecutable="true" operaton:historyTimeToLive="1">
            <bpmn:startEvent id="start" />
            <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review" />
            <bpmn:userTask id="review" name="Review order" />
            <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="ship" />
            <bpmn:serviceTask id="ship" name="Ship order" operaton:type="external" operaton:topic="{topic}" />
            <bpmn:sequenceFlow id="f3" sourceRef="ship" targetRef="end" />
            <bpmn:endEvent id="end" />
          </bpmn:process>
        </bpmn:definitions>

        """;

    /// <summary>Waits at a timer: a job that has not failed.</summary>
    public static string TimerProcess(string key) => $"""
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                          xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                          targetNamespace="http://example.org/sdk-it">
          <bpmn:process id="{key}" isExecutable="true" operaton:historyTimeToLive="1">
            <bpmn:startEvent id="start" />
            <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="timer" />
            <bpmn:intermediateCatchEvent id="timer" name="Wait a day">
              <bpmn:timerEventDefinition><bpmn:timeDuration>P1D</bpmn:timeDuration></bpmn:timerEventDefinition>
            </bpmn:intermediateCatchEvent>
            <bpmn:sequenceFlow id="f2" sourceRef="timer" targetRef="end" />
            <bpmn:endEvent id="end" />
          </bpmn:process>
        </bpmn:definitions>

        """;

    /// <summary>Waits for a message.</summary>
    public static string MessageProcess(string key, string message) => $"""
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                          xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                          targetNamespace="http://example.org/sdk-it">
          <bpmn:message id="msg" name="{message}" />
          <bpmn:process id="{key}" isExecutable="true" operaton:historyTimeToLive="1">
            <bpmn:startEvent id="start" />
            <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="wait" />
            <bpmn:intermediateCatchEvent id="wait" name="Payment received">
              <bpmn:messageEventDefinition messageRef="msg" />
            </bpmn:intermediateCatchEvent>
            <bpmn:sequenceFlow id="f2" sourceRef="wait" targetRef="end" />
            <bpmn:endEvent id="end" />
          </bpmn:process>
        </bpmn:definitions>

        """;

    /// <summary>A user task with a form that is part of the deployment (<c>embedded:deployment:</c>).</summary>
    public static string FormProcess(string key, string formFile) => $"""
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                          xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                          targetNamespace="http://example.org/sdk-it">
          <bpmn:process id="{key}" isExecutable="true" operaton:historyTimeToLive="1">
            <bpmn:startEvent id="start" operaton:formKey="embedded:deployment:{formFile}" />
            <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="fill" />
            <bpmn:userTask id="fill" name="Fill in" operaton:formKey="embedded:deployment:{formFile}" />
            <bpmn:sequenceFlow id="f2" sourceRef="fill" targetRef="end" />
            <bpmn:endEvent id="end" />
          </bpmn:process>
        </bpmn:definitions>

        """;

    /// <summary>A process with a start form whose form file is a JSON form (<c>operaton-forms</c>) deployed next to it.</summary>
    public static string FormJsonProcess(string key, string formFile) => $"""
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                          xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                          targetNamespace="http://example.org/sdk-it">
          <bpmn:process id="{key}" isExecutable="true" operaton:historyTimeToLive="1">
            <bpmn:startEvent id="start" operaton:formKey="operaton-forms:deployment:{formFile}" />
            <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="fill" />
            <bpmn:userTask id="fill" name="Fill in" operaton:formKey="operaton-forms:deployment:{formFile}" />
            <bpmn:sequenceFlow id="f2" sourceRef="fill" targetRef="end" />
            <bpmn:endEvent id="end" />
          </bpmn:process>
        </bpmn:definitions>

        """;

    /// <summary>
    /// A deployment of several files in one call. The document has one file part, so the generated call deploys one file: this is the
    /// way around it, a multipart request of your own through the same <see cref="HttpClient"/> (the engine deploys every part).
    /// </summary>
    public static async Task<DeploymentWithDefinitionsDto> DeployFiles(string name, params (string Name, byte[] Content)[] files)
    {
        using var http = new HttpClient();
        using var form = new MultipartFormDataContent();
        form.Add(new StringContent(name), "deployment-name");
        form.Add(new StringContent("false"), "enable-duplicate-filtering");
        for (var i = 0; i < files.Length; i++)
        {
            var part = new ByteArrayContent(files[i].Content);
            part.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
            form.Add(part, i == 0 ? "data" : "data" + (i + 1), files[i].Name);
        }

        using var response = await http.PostAsync(Url + "/deployment/create", form);
        var text = await response.Content.ReadAsStringAsync();
        Assert.True(response.IsSuccessStatusCode, text);
        return Newtonsoft.Json.JsonConvert.DeserializeObject<DeploymentWithDefinitionsDto>(text, OperatonJson.CreateSettings())!;
    }

    /// <summary>The DTO of an update from the task that was read: PUT /task/{id} replaces the whole task, a field that is not sent is cleared.</summary>
    public static TaskDto ToUpdate(TaskWithAttachmentAndCommentDto read)
    {
        var update = new TaskDto();
        foreach (var property in typeof(TaskDto).GetProperties(BindingFlags.Public | BindingFlags.Instance))
        {
            var source = typeof(TaskWithAttachmentAndCommentDto).GetProperty(property.Name);
            if (source is not null && source.PropertyType == property.PropertyType && property.CanWrite)
            {
                property.SetValue(update, source.GetValue(read));
            }
        }

        return update;
    }
}
