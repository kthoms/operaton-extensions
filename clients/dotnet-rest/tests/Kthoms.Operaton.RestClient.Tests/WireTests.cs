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


using Kthoms.Operaton.RestClient.Api;
using Kthoms.Operaton.RestClient.Model;
using Newtonsoft.Json.Linq;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>What goes over the wire: dates in body, query and form, and the typed values.</summary>
public class WireTests
{
    public static TheoryData<string, string> Dates => new()
    {
        { "2030-01-23T11:42:42.123+00:00", "2030-01-23T11:42:42.123+0000" },
        { "2030-01-23T17:12:42.123+05:30", "2030-01-23T17:12:42.123+0530" },
        { "2030-01-23T08:12:42.123-03:30", "2030-01-23T08:12:42.123-0330" },
        { "2030-01-23T13:42:42.123456+02:00", "2030-01-23T13:42:42.123+0200" },
        { "2030-01-23T13:42:42.000+02:00", "2030-01-23T13:42:42.000+0200" },
        { "1969-12-31T23:59:59.9995+00:00", "1969-12-31T23:59:59.999+0000" },
    };

    private static DateTimeOffset At(string text) => DateTimeOffset.Parse(text, System.Globalization.CultureInfo.InvariantCulture);

    [Theory]
    [MemberData(nameof(Dates))]
    public async Task ADateInABodyIsInTheEnginesForm(string input, string expected)
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        await client.Api<ITaskApi>().QueryTasksAsync(taskQueryDto: new TaskQueryDto { DueDate = At(input) });
        var body = Helpers.Json(stub.Requests.Single().BodyText);
        Assert.Equal(expected, (string?)body["dueDate"]);
    }

    [Theory]
    [MemberData(nameof(Dates))]
    public async Task ADateInAQueryParameterIsInTheEnginesForm(string input, string expected)
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        await client.Api<IHistoricProcessInstanceApi>().GetHistoricProcessInstancesAsync(finishedAfter: At(input));
        Assert.Equal("finishedAfter=" + expected, Uri.UnescapeDataString(stub.Requests.Single().Query));
    }

    [Theory]
    [MemberData(nameof(Dates))]
    public async Task ADateInAFormFieldIsInTheEnginesForm(string input, string expected)
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        await client.Api<IDeploymentApi>().CreateDeploymentAsync(deploymentActivationTime: At(input), data: OperatonFile.FromText("a.bpmn", "<x/>"));
        var part = Helpers.Parts(stub.Requests.Single()).Single(p => p.Name == "deployment-activation-time");
        Assert.Equal(expected, part.Text);
    }

    [Theory]
    [MemberData(nameof(Dates))]
    public async Task TheFormatterWritesWhatTheStringDateFiltersOfGetTaskTake(string input, string expected)
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        await client.Api<ITaskApi>().GetTasksAsync(dueAfter: OperatonDates.Format(At(input)));
        Assert.Equal("dueAfter=" + expected, Uri.UnescapeDataString(stub.Requests.Single().Query));
    }

    [Fact]
    public async Task ARequiredEnumThatWasLeftOutIsRefusedBeforeAnythingIsSent()
    {
        using var stub = new StubServer(_ => new Reply(204));
        using var client = Helpers.Client(stub);
        var instruction = new ProcessInstanceModificationInstructionDto { ActivityId = "u" };
        var e = await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IProcessInstanceApi>().ModifyProcessInstanceAsync("p", new ProcessInstanceModificationDto(instructions: new() { instruction })));
        Assert.Contains("Type", Helpers.Everything(e), StringComparison.Ordinal);
        Assert.Empty(stub.Requests);
    }

    [Fact]
    public async Task ADateInAnUntypedValueIsInTheEnginesFormOrRefused()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        var variables = new Dictionary<string, VariableValueDto>
        {
            ["offset"] = new(At("2030-01-23T17:12:42.123456+05:30"), "Date"),
            ["utc"] = new(new DateTime(2030, 1, 23, 11, 42, 42, 7, DateTimeKind.Utc), "Date"),
            ["nested"] = new(new Dictionary<string, object> { ["at"] = At("1969-12-31T23:59:59.9995+00:00"), ["list"] = new object[] { At("2030-01-23T13:42:42+02:00") } }, "Json"),
        };
        await client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k", new StartProcessInstanceDto(variables: variables));
        var body = Helpers.Json(stub.Requests.Single().BodyText);
        Assert.Equal("2030-01-23T17:12:42.123+0530", (string?)body["variables"]!["offset"]!["value"]);
        Assert.Equal("2030-01-23T11:42:42.007+0000", (string?)body["variables"]!["utc"]!["value"]);
        Assert.Equal("1969-12-31T23:59:59.999+0000", (string?)body["variables"]!["nested"]!["value"]!["at"]);
        Assert.Equal("2030-01-23T13:42:42.000+0200", (string?)body["variables"]!["nested"]!["value"]!["list"]![0]);

        stub.Handler = _ => throw new InvalidOperationException("nothing may be sent");
        var before = stub.Requests.Count;
        var unspecified = new VariableValueDto(new DateTime(2030, 1, 23, 13, 42, 42, DateTimeKind.Unspecified), "Date");
        await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k", new StartProcessInstanceDto(variables: new() { ["x"] = unspecified })));
        var dateOnly = new VariableValueDto(new DateOnly(2030, 1, 23), "Date");
        await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k", new StartProcessInstanceDto(variables: new() { ["x"] = dateOnly })));
        Assert.Equal(before, stub.Requests.Count);
    }

    [Fact]
    public async Task DatesInAnswersAreReadInEveryForm()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"id":"1","created":"2030-01-23T13:42:42.000+0200","due":"2030-01-23T11:42:42.123456Z","followUp":"2030-01-23T13:42:42+02:00"}"""));
        using var client = Helpers.Client(stub);
        var task = await client.Api<ITaskApi>().GetTaskAsync("1");
        Assert.Equal(new DateTimeOffset(2030, 1, 23, 11, 42, 42, TimeSpan.Zero), task.Created);
        Assert.Equal(new DateTimeOffset(2030, 1, 23, 11, 42, 42, 123, TimeSpan.Zero), task.Due);
        Assert.Equal(new DateTimeOffset(2030, 1, 23, 11, 42, 42, TimeSpan.Zero), task.FollowUp);
    }

    [Fact]
    public async Task StringsThatLookLikeDatesStayStringsAndNumbersKeepTheirType()
    {
        const string answer = """
            {"a":{"type":"String","value":"2030-01-23T13:42:42.000+0200"},"b":{"type":"Long","value":9223372036854775807},
             "c":{"type":"Double","value":0.1},"d":{"type":"Double","value":1.0},"e":{"type":"Integer","value":-5},
             "f":{"type":"Boolean","value":true},"g":{"type":"Null","value":null},"h":{"type":"Json","value":"{\"x\":\"2030-01-23T13:42:42.000+0200\"}"},
             "i":{"type":"Double","value":3.141592653589793}}
            """;
        using var stub = new StubServer(_ => Reply.Json(answer));
        using var client = Helpers.Client(stub);
        var v = await client.Api<IProcessInstanceApi>().GetProcessInstanceVariablesAsync("1");
        Assert.Equal("2030-01-23T13:42:42.000+0200", Assert.IsType<string>(v["a"].Value));
        Assert.Equal(long.MaxValue, Assert.IsType<long>(v["b"].Value));
        Assert.Equal(0.1, Assert.IsType<double>(v["c"].Value));
        Assert.Equal(1.0, Assert.IsType<double>(v["d"].Value));
        Assert.Equal(-5L, Assert.IsType<long>(v["e"].Value));
        Assert.Equal(true, v["f"].Value);
        Assert.Null(v["g"].Value);
        Assert.Equal("""{"x":"2030-01-23T13:42:42.000+0200"}""", Assert.IsType<string>(v["h"].Value));
        Assert.Equal(3.141592653589793, v["i"].Value);
    }

    [Fact]
    public async Task ValuesAreSentWithTheirTypeAndPrecision()
    {
        using var stub = new StubServer(_ => Reply.Json("{}"));
        using var client = Helpers.Client(stub);
        var variables = new Dictionary<string, VariableValueDto>
        {
            ["s"] = new("2030-01-23T13:42:42.000+0200", "String"),
            ["i"] = new(42, "Integer"),
            ["l"] = new(long.MaxValue, "Long"),
            ["d"] = new(0.1 + 0.2, "Double"),
            ["b"] = new(true, "Boolean"),
            ["n"] = new(null!, "Null"),
        };
        await client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k", new StartProcessInstanceDto(variables: variables));
        var sent = Helpers.Json(stub.Requests.Single().BodyText)["variables"]!;
        Assert.Equal("2030-01-23T13:42:42.000+0200", (string?)sent["s"]!["value"]);
        Assert.Equal(JTokenType.Integer, sent["l"]!["value"]!.Type);
        Assert.Equal(long.MaxValue, (long)sent["l"]!["value"]!);
        Assert.Equal(0.1 + 0.2, (double)sent["d"]!["value"]!);
        Assert.Equal(JTokenType.Float, sent["d"]!["value"]!.Type);
        Assert.True((bool)sent["b"]!["value"]!);
        Assert.Equal("Null", (string?)sent["n"]!["type"]);
    }

    [Fact]
    public async Task NaNAndInfinityAreRefusedAndNothingIsSent()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        foreach (var bad in new object[] { double.NaN, double.PositiveInfinity, double.NegativeInfinity, float.NaN })
        {
            var dto = new StartProcessInstanceDto(variables: new() { ["x"] = new VariableValueDto(bad, "Double") });
            await Assert.ThrowsAnyAsync<Exception>(() => client.Api<IProcessDefinitionApi>().StartProcessInstanceByKeyAsync("k", dto));
        }

        Assert.Empty(stub.Requests);
    }

    [Fact]
    public async Task AnUntypedValueTakesAStringANumberAndABooleanInTheBodyAndInTheQuery()
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        var api = client.Api<IHistoricVariableInstanceApi>();
        await api.GetHistoricVariableInstancesAsync(variableValue: "text");
        await api.GetHistoricVariableInstancesAsync(variableValue: 42L);
        await api.GetHistoricVariableInstancesAsync(variableValue: true);
        await api.GetHistoricVariableInstancesAsync(variableValue: 1.5);
        Assert.Equal(new[] { "variableValue=text", "variableValue=42", "variableValue=true", "variableValue=1.5" }, stub.Requests.Select(r => r.Query));
        await api.QueryHistoricVariableInstancesAsync(historicVariableInstanceQueryDto: new HistoricVariableInstanceQueryDto { VariableValue = 5L });
        await api.QueryHistoricVariableInstancesAsync(historicVariableInstanceQueryDto: new HistoricVariableInstanceQueryDto { VariableValue = "x" });
        await api.QueryHistoricVariableInstancesAsync(historicVariableInstanceQueryDto: new HistoricVariableInstanceQueryDto { VariableValue = false });
        Assert.Equal(new[] { "5", "\"x\"", "false" }, stub.Requests.Skip(4).Select(r => Helpers.Json(r.BodyText)["variableValue"]!.ToString(Newtonsoft.Json.Formatting.None)));
    }

    [Fact]
    public async Task UntypedValuesInAnswersAreReadAsStringNumberOrBoolean()
    {
        const string answer = """[{"id":"1","name":"a","value":"2030-01-23T13:42:42.000+0200"},{"id":"2","name":"b","value":7},{"id":"3","name":"c","value":false},{"id":"4","name":"d","value":2.5}]""";
        using var stub = new StubServer(_ => Reply.Json(answer));
        using var client = Helpers.Client(stub);
        var list = await client.Api<IHistoricVariableInstanceApi>().GetHistoricVariableInstancesAsync();
        Assert.Equal(new object?[] { "2030-01-23T13:42:42.000+0200", 7L, false, 2.5 }, list.Select(v => v.Value).ToArray());
    }

    [Fact]
    public async Task UnknownPropertiesAndUnknownEnumValuesDoNotBreakReading()
    {
        using var stub = new StubServer(_ => Reply.Json("""{"id":"1","name":"n","brandNewProperty":{"x":[1,2]},"delegationState":"FUTURE_STATE"}"""));
        using var client = Helpers.Client(stub);
        var task = await client.Api<ITaskApi>().GetTaskAsync("1");
        Assert.Equal("n", task.Name);
        Assert.Null(task.DelegationState);

        stub.Handler = _ => Reply.Json("""{"id":"1","name":"n","delegationState":"PENDING"}""");
        Assert.Equal(TaskWithAttachmentAndCommentDto.DelegationStateEnum.PENDING, (await client.Api<ITaskApi>().GetTaskAsync("1")).DelegationState);
    }

    [Fact]
    public async Task OnlyTheParametersThatWereGivenAreInTheQuery()
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        await client.Api<IHistoricProcessInstanceApi>().GetHistoricProcessInstancesAsync(processInstanceId: "x y");
        Assert.Equal("/engine-rest/history/process-instance?processInstanceId=x%20y", stub.Requests.Single().RawUrl);
    }

    [Fact]
    public async Task NullsAreNotSent()
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        await client.Api<ITaskApi>().QueryTasksAsync(taskQueryDto: new TaskQueryDto { Assignee = "a" });
        var sent = stub.Requests.Single().BodyText;
        Assert.Equal("a", (string?)Helpers.Json(sent)["assignee"]);
        Assert.DoesNotContain("null", sent, StringComparison.Ordinal);
    }

    [Fact]
    public void ToJsonOfAModelUsesTheEnginesDateForm()
    {
        var task = new TaskDto { Due = At("2030-01-23T17:12:42.123456+05:30") };
        Assert.Contains("\"due\": \"2030-01-23T17:12:42.123+0530\"", task.ToJson(), StringComparison.Ordinal);
    }

    [Fact]
    public async Task ADateInAnUntypedQueryParameterGoesOutInTheEnginesFormOrIsRefused()
    {
        using var stub = new StubServer(_ => Reply.Json("[]"));
        using var client = Helpers.Client(stub);
        var api = client.Api<IHistoricVariableInstanceApi>();
        await api.GetHistoricVariableInstancesAsync(variableValue: new DateTimeOffset(2030, 1, 23, 13, 42, 42, 123, TimeSpan.FromHours(2)));
        await api.GetHistoricVariableInstancesAsync(variableValue: new DateTime(2030, 1, 23, 11, 42, 42, DateTimeKind.Utc));
        Assert.Equal(
            new[] { "variableValue=2030-01-23T13:42:42.123+0200", "variableValue=2030-01-23T11:42:42.000+0000" },
            stub.Requests.Select(r => Uri.UnescapeDataString(r.Query)));
        foreach (object value in new object[] { new DateOnly(2030, 1, 23), new TimeOnly(13, 42), new DateTime(2030, 1, 23, 11, 42, 42, DateTimeKind.Unspecified) })
        {
            await Assert.ThrowsAsync<ArgumentException>(() => api.GetHistoricVariableInstancesAsync(variableValue: value));
        }

        Assert.Equal(2, stub.Requests.Count); // the refused ones were not sent
    }
}
