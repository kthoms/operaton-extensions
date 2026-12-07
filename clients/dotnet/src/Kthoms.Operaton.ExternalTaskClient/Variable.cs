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
using System.Globalization;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Kthoms.Operaton.ExternalTaskClient;

/// <summary>The engine's value types that the client maps to a .NET type. Everything else is <see cref="Other"/> and passed through unchanged.</summary>
public enum VariableType
{
    String,
    Boolean,
    Short,
    Integer,
    Long,
    Double,
    Date,
    Json,
    Xml,
    Bytes,
    Object,
    File,
    Null,
    Other,
}

/// <summary>
/// A typed process variable. The type is the engine's: <c>Of(int)</c> is Integer, <c>Of(long)</c> is Long, and the
/// <c>As…</c> accessors never convert between types (a Long is not read as an Integer); a mismatch throws
/// <see cref="VariableException"/>. The one exception is <see cref="AsLong"/>, which also reads a Short or an Integer (lossless widening).
/// </summary>
public sealed partial class Variable
{
    private const string DateFormat = "yyyy-MM-dd'T'HH:mm:ss.fffzzz";

    private readonly object? value;
    private readonly JsonNode? rawValue;
    private readonly JsonNode? valueInfo;

    private Variable(VariableType type, string typeName, object? value, JsonNode? rawValue = null, JsonNode? valueInfo = null)
    {
        Type = type;
        TypeName = typeName;
        this.value = value;
        this.rawValue = rawValue;
        this.valueInfo = valueInfo;
    }

    public VariableType Type { get; }

    /// <summary>The engine's name of the type (<c>String</c>, <c>Long</c>, <c>Object</c>, <c>Bytes</c>, ...).</summary>
    public string TypeName { get; }

    /// <summary>The value as a .NET object (string, bool, short, int, long, double, <see cref="DateTimeOffset"/>, <see cref="JsonNode"/>, <c>byte[]</c> for Bytes and File, the serialized text for Object and Xml), <c>null</c> for Null and null values; the raw JSON for <see cref="VariableType.Other"/>.</summary>
    public object? Value => Type == VariableType.Other ? rawValue : value;

    public static Variable Of(string? value) => new(VariableType.String, "String", value);

    public static Variable Of(bool value) => new(VariableType.Boolean, "Boolean", value);

    public static Variable Of(int value) => new(VariableType.Integer, "Integer", value);

    public static Variable Of(long value) => new(VariableType.Long, "Long", value);

    public static Variable Of(double value) =>
        double.IsFinite(value)
            ? new(VariableType.Double, "Double", value)
            : throw new ArgumentOutOfRangeException(nameof(value), value, "a Double variable must be finite");

    public static Variable Of(DateTimeOffset value) => new(VariableType.Date, "Date", value);

    /// <summary>A JSON variable; it is sent as the engine's JSON text.</summary>
    public static Variable Json(JsonNode? value) => new(VariableType.Json, "Json", value?.DeepClone());

    /// <summary>A JSON variable from JSON text; invalid text throws.</summary>
    public static Variable Json(string jsonText)
    {
        ArgumentNullException.ThrowIfNull(jsonText);
        try
        {
            return new(VariableType.Json, "Json", JsonNode.Parse(jsonText));
        }
        catch (JsonException e)
        {
            throw new ArgumentException("not valid JSON: " + e.Message, nameof(jsonText), e);
        }
    }

    public static Variable Of(short value) => new(VariableType.Short, "Short", value);

    /// <summary>An Xml variable from XML text (not validated: the engine stores the text).</summary>
    public static Variable Xml(string xml)
    {
        ArgumentNullException.ThrowIfNull(xml);
        return new(VariableType.Xml, "Xml", xml);
    }

    /// <summary>A Bytes variable (base64 on the wire); the array is copied.</summary>
    public static Variable Bytes(byte[] content)
    {
        ArgumentNullException.ThrowIfNull(content);
        return new(VariableType.Bytes, "Bytes", (byte[])content.Clone());
    }

    /// <summary>
    /// A serialized Object variable: the serialized value, the Java class name the engine uses to deserialize it and the
    /// serialization data format (for example <c>application/json</c>). Both names are required.
    /// </summary>
    public static Variable Object(string serialized, string objectTypeName, string serializationDataFormat)
    {
        ArgumentNullException.ThrowIfNull(serialized);
        ArgumentException.ThrowIfNullOrWhiteSpace(objectTypeName);
        ArgumentException.ThrowIfNullOrWhiteSpace(serializationDataFormat);
        var info = new JsonObject { ["objectTypeName"] = objectTypeName, ["serializationDataFormat"] = serializationDataFormat };
        return new(VariableType.Object, "Object", serialized, valueInfo: info);
    }

    /// <summary>A File variable (base64 content on the wire); the array is copied. The MIME type is optional.</summary>
    public static Variable File(string fileName, string? mimeType, byte[] content)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(fileName);
        ArgumentNullException.ThrowIfNull(content);
        var info = new JsonObject { ["filename"] = fileName };
        if (!string.IsNullOrEmpty(mimeType))
        {
            info["mimetype"] = mimeType;
        }

        return new(VariableType.File, "File", (byte[])content.Clone(), valueInfo: info);
    }

    public static Variable Null() => new(VariableType.Null, "Null", null);

    public string? AsString() => Require(VariableType.String) is { } v ? (string)v : null;

    public bool AsBoolean() => (bool)RequireValue(VariableType.Boolean);

    public short AsShort() => (short)RequireValue(VariableType.Short);

    public int AsInt() => (int)RequireValue(VariableType.Integer);

    /// <summary>Reads a Long, or a Short or an Integer widened to long.</summary>
    public long AsLong() =>
        Type switch
        {
            VariableType.Short => (short)RequireValue(VariableType.Short),
            VariableType.Integer => (int)RequireValue(VariableType.Integer),
            _ => (long)RequireValue(VariableType.Long),
        };

    public double AsDouble() => (double)RequireValue(VariableType.Double);

    public DateTimeOffset AsDate() => (DateTimeOffset)RequireValue(VariableType.Date);

    public JsonNode? AsJson() => Require(VariableType.Json) as JsonNode;

    /// <summary>Reads an Xml variable's text.</summary>
    public string AsXml() => (string)RequireValue(VariableType.Xml);

    /// <summary>Reads a Bytes variable's content (a copy), or a File variable's content.</summary>
    public byte[] AsBytes() =>
        Type is VariableType.Bytes or VariableType.File
            ? (byte[])((byte[])RequireValue(Type)).Clone()
            : throw new VariableException($"the variable is {TypeName}, not Bytes or File");

    /// <summary>Reads a serialized Object variable's serialized text (the engine's, fetched without deserialization).</summary>
    public string AsSerializedObject() => (string)RequireValue(VariableType.Object);

    /// <summary>The Java class name of an Object variable.</summary>
    public string ObjectTypeName => Info(VariableType.Object, "objectTypeName");

    /// <summary>The serialization data format of an Object variable (for example <c>application/json</c>).</summary>
    public string SerializationDataFormat => Info(VariableType.Object, "serializationDataFormat");

    /// <summary>The file name of a File variable.</summary>
    public string FileName => Info(VariableType.File, "filename");

    /// <summary>The MIME type of a File variable, or <c>null</c> when it has none.</summary>
    public string? MimeType => Type == VariableType.File
        ? valueInfo?["mimetype"] is JsonValue m && m.TryGetValue<string>(out var s) ? s : null
        : throw new VariableException($"the variable is {TypeName}, not File");

    public override string ToString() =>
        value is byte[] bytes ? $"{TypeName}({bytes.Length} bytes)" : $"{TypeName}({Value ?? "null"})";

    private string Info(VariableType expected, string key) =>
        Type != expected
            ? throw new VariableException($"the variable is {TypeName}, not {expected}")
            : valueInfo?[key] is JsonValue v && v.TryGetValue<string>(out var s)
                ? s
                : throw new VariableException($"the {expected} variable has no '{key}' in its value info");

    private object? Require(VariableType expected) =>
        Type == expected
            ? value
            : throw new VariableException($"the variable is {TypeName}, not {expected}");

    private object RequireValue(VariableType expected) =>
        Require(expected) ?? throw new VariableException($"the {expected} variable has no value (null)");

    /// <summary>Decodes <c>{"value": ..., "type": ..., "valueInfo": ...}</c>.</summary>
    internal static Variable FromEngine(JsonNode? node)
    {
        if (node is not JsonObject o)
        {
            throw new VariableException("a variable must be a JSON object with value and type");
        }

        var typeName = o["type"] is JsonValue t && t.TryGetValue<string>(out var s) ? s : throw new VariableException("the variable has no type");
        var raw = o["value"];
        var info = o["valueInfo"];
        try
        {
            switch (typeName.ToUpperInvariant())
            {
                case "STRING":
                    return new(VariableType.String, typeName, raw is null ? null : raw.GetValue<string>());
                case "BOOLEAN":
                    return new(VariableType.Boolean, typeName, raw is null ? null : raw.GetValue<bool>());
                case "SHORT":
                    return new(VariableType.Short, typeName, raw is null ? null : raw.GetValue<short>());
                case "INTEGER":
                    return new(VariableType.Integer, typeName, raw is null ? null : raw.GetValue<int>());
                case "LONG":
                    return new(VariableType.Long, typeName, raw is null ? null : raw.GetValue<long>());
                case "DOUBLE":
                    return new(VariableType.Double, typeName, raw is null ? null : raw.GetValue<double>());
                case "DATE":
                    return new(VariableType.Date, typeName, raw is null ? null : ParseDate(raw.GetValue<string>()));
                case "JSON":
                    return new(VariableType.Json, typeName, raw is null ? null : JsonNode.Parse(raw.GetValue<string>()));
                case "XML":
                    return new(VariableType.Xml, typeName, raw is null ? null : raw.GetValue<string>());
                case "BYTES":
                    return new(VariableType.Bytes, typeName, raw is null ? null : Convert.FromBase64String(raw.GetValue<string>()));
                case "OBJECT":
                    return new(VariableType.Object, typeName, raw is null ? null : raw.GetValue<string>(), valueInfo: info?.DeepClone());
                case "FILE":
                    return new(VariableType.File, typeName, raw is null ? null : Convert.FromBase64String(raw.GetValue<string>()), valueInfo: info?.DeepClone());
                case "NULL":
                    return new(VariableType.Null, typeName, null);
                default:
                    return new(VariableType.Other, typeName, null, raw?.DeepClone(), info?.DeepClone());
            }
        }
        catch (Exception e) when (e is FormatException or InvalidOperationException or JsonException or OverflowException)
        {
            throw new VariableException($"cannot decode the {typeName} variable value {raw?.ToJsonString()}: {e.Message}", e);
        }
    }

    /// <summary>Encodes for fetch-and-lock responses' counterpart: complete, failure and bpmnError bodies.</summary>
    internal JsonObject ToEngine()
    {
        var o = new JsonObject { ["type"] = TypeName };
        switch (Type)
        {
            case VariableType.Date:
                o["value"] = FormatDate((DateTimeOffset)value!);
                break;
            case VariableType.Json:
                o["value"] = value is JsonNode j ? j.ToJsonString() : "null";
                break;
            case VariableType.Null:
                o["value"] = null;
                break;
            case VariableType.File when value is null:
                // A fetched File carries no content (fetch-and-lock does not return it); sending it
                // back would replace the stored file with nothing.
                throw new VariableException(
                    $"the File variable '{FileName}' has no content (a fetched File cannot be sent back); create one with Variable.File");
            case VariableType.Bytes:
            case VariableType.File:
            case VariableType.Object:
                o["value"] = value switch
                {
                    null => null,
                    byte[] b => JsonValue.Create(Convert.ToBase64String(b)),
                    string s => JsonValue.Create(s),
                    _ => throw new VariableException($"unsupported value {value}"),
                };
                if (valueInfo is not null)
                {
                    o["valueInfo"] = valueInfo.DeepClone();
                }

                break;
            case VariableType.Other:
                o["value"] = rawValue?.DeepClone();
                if (valueInfo is not null)
                {
                    o["valueInfo"] = valueInfo.DeepClone();
                }

                break;
            default:
                o["value"] = value switch
                {
                    null => null,
                    string s => JsonValue.Create(s),
                    bool b => JsonValue.Create(b),
                    short sh => JsonValue.Create(sh),
                    int i => JsonValue.Create(i),
                    long l => JsonValue.Create(l),
                    double d => JsonValue.Create(d),
                    _ => throw new VariableException($"unsupported value {value}"),
                };
                break;
        }

        return o;
    }

    private static string FormatDate(DateTimeOffset date) =>
        OffsetColon().Replace(date.ToString(DateFormat, CultureInfo.InvariantCulture), "$1$2");

    private static DateTimeOffset ParseDate(string text) =>
        DateTimeOffset.ParseExact(OffsetNoColon().Replace(text, "$1:$2"), DateFormat, CultureInfo.InvariantCulture, DateTimeStyles.None);

    [GeneratedRegex(@"([+-]\d{2}):(\d{2})$")]
    private static partial Regex OffsetColon();

    [GeneratedRegex(@"([+-]\d{2})(\d{2})$")]
    private static partial Regex OffsetNoColon();
}
