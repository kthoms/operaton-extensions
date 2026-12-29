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
using System.Linq;
using System.Text.Json.Nodes;
using Xunit;

namespace Kthoms.Operaton.ExternalTaskClient.Tests;

public class VariableTests
{
    private static Variable RoundTrip(Variable v) => Variable.FromEngine(JsonNode.Parse(v.ToEngine().ToJsonString()));

    [Fact]
    public void Types_are_the_engines_and_never_converted()
    {
        Assert.Equal(VariableType.Integer, Variable.Of(1).Type);
        Assert.Equal(VariableType.Long, Variable.Of(1L).Type);
        Assert.Equal(VariableType.Double, Variable.Of(1.5).Type);
        Assert.Equal("Integer", Variable.Of(1).TypeName);
        Assert.Equal("Long", Variable.Of(1L).TypeName);

        Assert.Throws<VariableException>(() => Variable.Of(1L).AsInt());
        Assert.Throws<VariableException>(() => Variable.Of(1).AsDouble());
        Assert.Throws<VariableException>(() => Variable.Of("1").AsInt());
        Assert.Throws<VariableException>(() => Variable.Of(true).AsString());
        Assert.Equal(7L, Variable.Of(7).AsLong()); // lossless widening is the one documented exception
    }

    [Fact]
    public void Every_mapped_type_survives_the_engine_representation()
    {
        Assert.Equal("héllo", RoundTrip(Variable.Of("héllo")).AsString());
        Assert.True(RoundTrip(Variable.Of(true)).AsBoolean());
        Assert.Equal(int.MinValue, RoundTrip(Variable.Of(int.MinValue)).AsInt());
        Assert.Equal(long.MaxValue, RoundTrip(Variable.Of(long.MaxValue)).AsLong());
        Assert.Equal(VariableType.Long, RoundTrip(Variable.Of(5L)).Type);
        Assert.Equal(0.1, RoundTrip(Variable.Of(0.1)).AsDouble());
        Assert.Equal(VariableType.Null, RoundTrip(Variable.Null()).Type);
        Assert.Null(RoundTrip(Variable.Null()).Value);
    }

    [Fact]
    public void A_json_variable_is_sent_as_json_text()
    {
        var v = Variable.Json("""{"a":[1,2],"b":"x"}""");
        var wire = v.ToEngine();
        Assert.Equal("Json", wire["type"]!.GetValue<string>());
        Assert.Equal("""{"a":[1,2],"b":"x"}""", wire["value"]!.GetValue<string>());

        var back = RoundTrip(v).AsJson()!;
        Assert.Equal(2, back["a"]!.AsArray().Count);
        Assert.Equal("x", back["b"]!.GetValue<string>());
        Assert.Throws<ArgumentException>(() => Variable.Json("{not json"));
    }

    [Fact]
    public void A_date_uses_the_engines_offset_format_and_keeps_the_instant()
    {
        var date = new DateTimeOffset(2024, 5, 17, 8, 30, 15, 123, TimeSpan.FromHours(2));
        var wire = Variable.Of(date).ToEngine()["value"]!.GetValue<string>();
        Assert.Equal("2024-05-17T08:30:15.123+0200", wire);

        var decoded = Variable.FromEngine(JsonNode.Parse("""{"type":"Date","value":"2024-05-17T06:30:15.123+0000"}""")).AsDate();
        Assert.Equal(date.ToUniversalTime(), decoded.ToUniversalTime());
        Assert.Equal(date, RoundTrip(Variable.Of(date)).AsDate());
    }

    [Fact]
    public void Types_without_a_mapping_pass_through_unchanged()
    {
        var node = JsonNode.Parse("""{"type":"Custom","value":{"a":1},"valueInfo":{"k":"v"}}""")!;
        var v = Variable.FromEngine(node);
        Assert.Equal(VariableType.Other, v.Type);
        Assert.Equal("Custom", v.TypeName);
        var wire = v.ToEngine();
        Assert.Equal("Custom", wire["type"]!.GetValue<string>());
        Assert.Equal(1, wire["value"]!["a"]!.GetValue<int>());
        Assert.Equal("v", wire["valueInfo"]!["k"]!.GetValue<string>());
    }

    [Fact]
    public void A_short_is_the_engines_Short_and_widens_only_to_long()
    {
        var v = Variable.Of((short)-12);
        Assert.Equal(VariableType.Short, v.Type);
        Assert.Equal("Short", v.TypeName);
        Assert.Equal("-12", v.ToEngine()["value"]!.ToJsonString());
        var back = RoundTrip(v);
        Assert.Equal(VariableType.Short, back.Type);
        Assert.Equal((short)-12, back.AsShort());
        Assert.Equal(-12L, back.AsLong());
        Assert.Equal(short.MaxValue, RoundTrip(Variable.Of(short.MaxValue)).AsShort());
        Assert.Throws<VariableException>(() => back.AsInt());
        Assert.Throws<VariableException>(() => Variable.Of(1).AsShort());
        Assert.Throws<VariableException>(() => Variable.FromEngine(JsonNode.Parse("""{"type":"Short","value":40000}""")));
    }

    [Fact]
    public void An_xml_variable_keeps_its_text()
    {
        const string Xml = "<a b=\"1\">h\u00e9llo</a>";
        var v = Variable.Xml(Xml);
        Assert.Equal("Xml", v.ToEngine()["type"]!.GetValue<string>());
        Assert.Equal(Xml, v.ToEngine()["value"]!.GetValue<string>());
        var back = RoundTrip(v);
        Assert.Equal(VariableType.Xml, back.Type);
        Assert.Equal(Xml, back.AsXml());
        Assert.Throws<VariableException>(() => back.AsString());
        Assert.Throws<VariableException>(() => Variable.Of(Xml).AsXml());
    }

    [Fact]
    public void Bytes_are_base64_on_the_wire_and_copied_in_and_out()
    {
        byte[] content = [0, 1, 2, 250, 255];
        var v = Variable.Bytes(content);
        Assert.Equal("AAEC+v8=", v.ToEngine()["value"]!.GetValue<string>());
        content[0] = 9; // the variable holds its own copy
        var back = RoundTrip(v);
        Assert.Equal(VariableType.Bytes, back.Type);
        Assert.Equal(new byte[] { 0, 1, 2, 250, 255 }, back.AsBytes());
        back.AsBytes()[1] = 9;
        Assert.Equal(1, back.AsBytes()[1]);
        Assert.Empty(RoundTrip(Variable.Bytes([])).AsBytes());
        Assert.Throws<VariableException>(() => Variable.Of("x").AsBytes());
        Assert.Throws<VariableException>(() => Variable.FromEngine(JsonNode.Parse("""{"type":"Bytes","value":"not base64!"}""")));
    }

    [Fact]
    public void An_object_carries_the_serialized_text_the_class_name_and_the_data_format()
    {
        var v = Variable.Object("""{"id":7}""", "com.acme.Order", "application/json");
        var wire = v.ToEngine();
        Assert.Equal("Object", wire["type"]!.GetValue<string>());
        Assert.Equal("""{"id":7}""", wire["value"]!.GetValue<string>());
        Assert.Equal("com.acme.Order", wire["valueInfo"]!["objectTypeName"]!.GetValue<string>());
        Assert.Equal("application/json", wire["valueInfo"]!["serializationDataFormat"]!.GetValue<string>());

        var back = RoundTrip(v);
        Assert.Equal(VariableType.Object, back.Type);
        Assert.Equal("""{"id":7}""", back.AsSerializedObject());
        Assert.Equal("com.acme.Order", back.ObjectTypeName);
        Assert.Equal("application/json", back.SerializationDataFormat);
        Assert.Throws<VariableException>(() => Variable.Of("x").ObjectTypeName);
        Assert.Throws<ArgumentException>(() => Variable.Object("{}", " ", "application/json"));
        Assert.Throws<ArgumentException>(() => Variable.Object("{}", "com.acme.Order", ""));
    }

    [Fact]
    public void A_fetched_object_keeps_unknown_value_info_when_sent_back()
    {
        var node = JsonNode.Parse("""{"type":"Object","value":"rO0=","valueInfo":{"objectTypeName":"java.util.ArrayList","serializationDataFormat":"application/x-java-serialized-object","extra":true}}""")!;
        var wire = Variable.FromEngine(node).ToEngine();
        Assert.Equal("rO0=", wire["value"]!.GetValue<string>());
        Assert.True(wire["valueInfo"]!["extra"]!.GetValue<bool>());
    }

    [Fact]
    public void A_file_value_info_uses_only_the_engine_keys()
    {
        // FileValueTypeImpl: filename, mimeType, encoding. A differently spelled key is dropped by the engine.
        var allowed = new[] { "filename", "mimeType", "encoding" };
        var info = Variable.File("a.txt", "text/plain", [1]).ToEngine()["valueInfo"]!.AsObject();
        Assert.Equal(["filename", "mimeType"], info.Select(p => p.Key).OrderBy(k => k, StringComparer.Ordinal));
        Assert.All(info.Select(p => p.Key), k => Assert.Contains(k, allowed));
    }

    [Fact]
    public void A_file_carries_name_mime_type_and_content()
    {
        var v = Variable.File("a.txt", "text/plain", [104, 105]);
        var wire = v.ToEngine();
        Assert.Equal("File", wire["type"]!.GetValue<string>());
        Assert.Equal("aGk=", wire["value"]!.GetValue<string>());
        Assert.Equal("a.txt", wire["valueInfo"]!["filename"]!.GetValue<string>());
        Assert.Equal("text/plain", wire["valueInfo"]!["mimeType"]!.GetValue<string>());

        var back = RoundTrip(v);
        Assert.Equal(VariableType.File, back.Type);
        Assert.Equal("a.txt", back.FileName);
        Assert.Equal("text/plain", back.MimeType);
        Assert.Equal(new byte[] { 104, 105 }, back.AsBytes());

        var noMime = RoundTrip(Variable.File("b.bin", null, [1]));
        Assert.Null(noMime.MimeType);
        Assert.Null(noMime.ToEngine()["valueInfo"]!["mimeType"]);
        Assert.Throws<ArgumentException>(() => Variable.File(" ", null, []));
        Assert.Throws<VariableException>(() => Variable.Of("x").FileName);
        Assert.Throws<VariableException>(() => Variable.Of("x").MimeType);
    }

    [Fact]
    public void A_fetched_file_without_content_is_a_typed_variable_whose_content_cannot_be_read()
    {
        var v = Variable.FromEngine(JsonNode.Parse("""{"type":"File","value":null,"valueInfo":{"filename":"big.pdf"}}"""));
        Assert.Equal(VariableType.File, v.Type);
        Assert.Equal("big.pdf", v.FileName);
        Assert.Throws<VariableException>(() => v.AsBytes());
        var e = Assert.Throws<VariableException>(() => v.ToEngine());
        Assert.Contains("big.pdf", e.Message);
    }

    [Fact]
    public void A_null_value_of_a_typed_variable_is_null_not_a_default()
    {
        var v = Variable.FromEngine(JsonNode.Parse("""{"type":"Integer","value":null}"""));
        Assert.Equal(VariableType.Integer, v.Type);
        Assert.Null(v.Value);
        Assert.Throws<VariableException>(() => v.AsInt());
    }

    [Theory]
    [InlineData("""{"type":"Integer","value":"12"}""")]
    [InlineData("""{"type":"Integer","value":3000000000}""")]
    [InlineData("""{"type":"Boolean","value":"yes"}""")]
    [InlineData("""{"type":"Date","value":"yesterday"}""")]
    [InlineData("""{"type":"Json","value":"{broken"}""")]
    [InlineData("""{"value":1}""")]
    [InlineData("""[1]""")]
    public void A_value_that_does_not_fit_its_type_is_a_decode_error(string wire)
    {
        Assert.Throws<VariableException>(() => Variable.FromEngine(JsonNode.Parse(wire)));
    }

    [Fact]
    public void Non_finite_doubles_are_rejected()
    {
        Assert.Throws<ArgumentOutOfRangeException>(() => Variable.Of(double.NaN));
        Assert.Throws<ArgumentOutOfRangeException>(() => Variable.Of(double.PositiveInfinity));
    }
}
