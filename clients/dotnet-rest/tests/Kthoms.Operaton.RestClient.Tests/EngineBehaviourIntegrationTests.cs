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
using System.Text;
using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Model;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>What the engine itself does where the client has to know it: a field it does not know, a form that is JSON.</summary>
[Collection(EngineCollection.Name)]
[Trait("Category", "Integration")]
public class EngineBehaviourIntegrationTests
{
    private static async Task<(int Status, string Body)> Post(string path, string json)
    {
        using var http = new HttpClient();
        using var response = await http.PostAsync(Engine.Url + path, new StringContent(json, Encoding.UTF8, "application/json"));
        return ((int)response.StatusCode, await response.Content.ReadAsStringAsync());
    }

    [Fact]
    public async Task TheEngineIgnoresAFieldOfARequestBodyItDoesNotKnowSoANewerFilterWidensTheResult()
    {
        // the README states this for every declared minor: a client that is older than the filter it is given asks for more, not for an error
        var (allStatus, all) = await Post("/history/process-instance/count", "{}");
        var (unknownStatus, unknown) = await Post("/history/process-instance/count", """{"aFilterOfANewerEngine":"x"}""");
        var (knownStatus, known) = await Post("/history/process-instance/count", """{"processDefinitionKey":"no-such-process-key"}""");
        Assert.Equal(200, allStatus);
        Assert.Equal(200, unknownStatus);
        Assert.Equal(200, knownStatus);
        var total = (long)Helpers.Json(all)["count"]!;
        Assert.True(total > 0, "the engine has history to count: " + all);
        Assert.Equal(total, (long)Helpers.Json(unknown)["count"]!);
        Assert.Equal(0L, (long)Helpers.Json(known)["count"]!);
    }

    [Fact]
    public async Task AFormTheEngineAnswersAsJsonArrivesAsTheExactTextOfTheDeployedFile()
    {
        // irregular white space, a key order and non-ASCII characters: a parsed and printed again form would differ
        const string form = "{\n    \"type\":   \"default\",\n  \"id\": \"f1\",\n\t\"components\": [ {\"label\": \"Größe ✓ \\u00fc\", \"type\":\"textfield\", \"key\":\"size\"} ]\n}\n";
        var key = Engine.Unique("sdk-it-form");
        var file = key + ".form";
        var deployment = await Engine.DeployFiles(Engine.Unique("sdk-it"), (key + ".bpmn", Encoding.UTF8.GetBytes(Engine.FormJsonProcess(key, file))), (file, Encoding.UTF8.GetBytes(form)));
        try
        {
            var definitionId = Assert.Single(deployment.DeployedProcessDefinitions!).Key;
            var definitions = Engine.Client.Api<IProcessDefinitionApi>();
            Assert.Equal(form, await definitions.GetDeployedStartFormAsync(definitionId));
            Assert.Equal(form, await definitions.GetDeployedStartFormByKeyAsync(key));
            var instance = await definitions.StartProcessInstanceByKeyAsync(key, new StartProcessInstanceDto());
            var tasks = Engine.Client.Api<ITaskApi>();
            var task = await Engine.Until("the task of the form", async () => (await tasks.GetTasksAsync(processInstanceId: instance.Id)).FirstOrDefault());
            Assert.Equal(form, await tasks.GetDeployedFormAsync(task.Id));
        }
        finally
        {
            await Engine.Client.Api<IDeploymentApi>().DeleteDeploymentAsync(deployment.Id, cascade: true);
        }
    }
}
