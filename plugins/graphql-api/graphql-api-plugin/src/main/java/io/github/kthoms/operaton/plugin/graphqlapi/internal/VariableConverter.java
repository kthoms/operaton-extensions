/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.internal;

import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiArgumentException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.SerializableValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Converts between engine typed values and the {@code Variable} / {@code VariableInput} GraphQL types. */
public final class VariableConverter {

    /** Mirrors the GraphQL enum {@code VariableValueType}. */
    public enum ValueType {
        STRING,
        INTEGER,
        LONG,
        SHORT,
        DOUBLE,
        BOOLEAN,
        DATE,
        BYTES,
        OBJECT,
        JSON,
        XML,
        FILE,
        NULL
    }

    /** Mirrors the GraphQL type {@code Variable}. */
    public record VariableView(
            String key, String value, ValueType valueType, String serializationDataFormat, String objectTypeName) {}

    private VariableConverter() {}

    public static List<VariableView> views(VariableMap variables) {
        return variables.keySet().stream()
                .map(name -> view(name, variables.getValueTyped(name)))
                .toList();
    }

    /** The GraphQL view of a typed value; fails for a value type this API does not know. */
    public static VariableView view(String name, TypedValue typed) {
        String typeName = typed.getType() == null ? "null" : typed.getType().getName();
        ValueType type;
        try {
            type = ValueType.valueOf(typeName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "variable '" + name + "' has the value type '" + typeName
                            + "' which the GraphQL API does not support",
                    e);
        }
        String serializationDataFormat = null;
        String objectTypeName = null;
        String text;
        // serialized values are read without deserializing: their classes may not be on this classpath
        if (typed instanceof ObjectValue object) {
            serializationDataFormat = object.getSerializationDataFormat();
            objectTypeName = object.getObjectTypeName();
            text = object.getValueSerialized();
        } else if (typed instanceof SerializableValue serializable && serializable.getValueSerialized() != null) {
            text = serializable.getValueSerialized();
        } else {
            text = plainText(typed);
        }
        return new VariableView(name, text, type, serializationDataFormat, objectTypeName);
    }

    private static String plainText(TypedValue typed) {
        Object value = typed.getValue();
        if (value == null) {
            return null;
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (typed instanceof FileValue file) {
            return file.getFilename();
        }
        return String.valueOf(value);
    }

    /**
     * Builds the engine variables from the {@code VariableInput} list of a mutation; null means none. An OBJECT
     * input is accepted only for a type in {@code allowedObjectTypes} and never in Java serialization.
     */
    public static Map<String, Object> toEngineVariables(
            List<Map<String, Object>> inputs, Set<String> allowedObjectTypes) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (inputs == null) {
            return result;
        }
        for (Map<String, Object> input : inputs) {
            String key = (String) input.get("key");
            if (result.containsKey(key)) {
                throw new GraphQlApiArgumentException("variable '" + key + "' is given more than once");
            }
            Object rawType = input.get("valueType");
            ValueType type = rawType == null ? ValueType.STRING : ValueType.valueOf(rawType.toString());
            result.put(key, toTyped(key, (String) input.get("value"), type, input, allowedObjectTypes));
        }
        return result;
    }

    private static TypedValue toTyped(
            String key, String value, ValueType type, Map<String, Object> input, Set<String> allowedObjectTypes) {
        try {
            return switch (type) {
                case STRING -> Variables.stringValue(value);
                case INTEGER -> Variables.integerValue(value == null ? null : Integer.valueOf(value));
                case LONG -> Variables.longValue(value == null ? null : Long.valueOf(value));
                case SHORT -> Variables.shortValue(value == null ? null : Short.valueOf(value));
                case DOUBLE -> Variables.doubleValue(value == null ? null : Double.valueOf(value));
                case BOOLEAN -> Variables.booleanValue(parseBoolean(value));
                case DATE -> Variables.dateValue(value == null ? null : Date.from(Instant.parse(value)));
                case OBJECT -> toObject(key, value, input, allowedObjectTypes);
                case NULL -> Variables.untypedNullValue();
                default ->
                    throw new GraphQlApiArgumentException(
                            "variable '" + key + "': the value type " + type + " cannot be set through the API");
            };
        } catch (NumberFormatException | DateTimeParseException e) {
            throw new GraphQlApiArgumentException(
                    "variable '" + key + "': '" + value + "' is not a valid " + type + " value: " + e.getMessage(), e);
        }
    }

    private static Boolean parseBoolean(String value) {
        if (value == null) {
            return null;
        }
        if (!value.equals("true") && !value.equals("false")) {
            throw new NumberFormatException("expected true or false");
        }
        return Boolean.valueOf(value);
    }

    private static TypedValue toObject(
            String key, String value, Map<String, Object> input, Set<String> allowedObjectTypes) {
        String format = (String) input.get("serializationDataFormat");
        String typeName = (String) input.get("objectTypeName");
        if (value == null || format == null || typeName == null) {
            throw new GraphQlApiArgumentException(
                    "variable '" + key + "': an OBJECT needs value, serializationDataFormat and objectTypeName");
        }
        if (format.toLowerCase(Locale.ROOT).contains("java-serialized-object")) {
            throw new GraphQlApiArgumentException(
                    "variable '" + key + "': Java serialization is never accepted for an OBJECT");
        }
        if (!allowedObjectTypes.contains(typeName)) {
            throw new GraphQlApiArgumentException("variable '" + key + "': objects of the type '" + typeName
                    + "' are not accepted; the API accepts OBJECT input only for the types configured in"
                    + " allowedObjectTypes");
        }
        return Variables.serializedObjectValue(value)
                .serializationDataFormat(format)
                .objectTypeName(typeName)
                .create();
    }
}
