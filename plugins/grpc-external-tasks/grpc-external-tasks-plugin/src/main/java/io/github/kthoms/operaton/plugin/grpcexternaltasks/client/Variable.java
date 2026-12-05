/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.WireValues;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A process variable with its Operaton value type, as it travels over gRPC.
 *
 * @param type the value type name ({@code String}, {@code Long}, {@code Json}, {@code Object}, {@code File},
 *     ...); {@code null} lets the engine infer it from the value
 * @param value the value: a String, Boolean, Integer, Long, Double, Date, byte[] or {@code null}; for
 *     {@code Json}, {@code Xml} and {@code Object} the serialized String. A file's content is not carried by a
 *     fetched task (see {@link TaskContext#binaryVariable}); it is sent as byte[]
 * @param valueInfo the value info (for example {@code objectTypeName} and {@code serializationDataFormat} of an
 *     Object, {@code filename} and {@code mimetype} of a File)
 */
public record Variable(String type, Object value, Map<String, Object> valueInfo) {

    public Variable {
        valueInfo = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(valueInfo, "valueInfo")));
    }

    /** A variable whose type follows the Java type of the value; {@code Variable}s are returned as they are. */
    public static Variable of(Object value) {
        if (value instanceof Variable variable) {
            return variable;
        }
        if (value == null) {
            return new Variable("Null", null, Map.of());
        }
        String type;
        if (value instanceof String) {
            type = "String";
        } else if (value instanceof Boolean) {
            type = "Boolean";
        } else if (value instanceof Integer) {
            type = "Integer";
        } else if (value instanceof Short) {
            type = "Short";
        } else if (value instanceof Long) {
            type = "Long";
        } else if (value instanceof Double || value instanceof Float) {
            type = "Double";
            value = ((Number) value).doubleValue();
        } else if (value instanceof Date) {
            type = "Date";
        } else if (value instanceof byte[]) {
            type = "Bytes";
        } else {
            throw new IllegalArgumentException(
                    "a value of the Java type " + value.getClass().getName()
                            + " has no default variable type; use Variable.json(...), Variable.object(...) or a supported type");
        }
        return new Variable(type, value, Map.of());
    }

    /** A JSON variable (Operaton Spin) from its serialized form. */
    public static Variable json(String json) {
        return new Variable("Json", json, Map.of());
    }

    /**
     * An Object variable from its serialized form. The server accepts it only when {@code objectTypeName} is in
     * its allowed object types and the format is not Java serialization.
     */
    public static Variable object(String serialized, String objectTypeName, String serializationDataFormat) {
        return new Variable(
                "Object",
                serialized,
                Map.of("objectTypeName", objectTypeName, "serializationDataFormat", serializationDataFormat));
    }

    /** A file variable. */
    public static Variable file(String filename, String mimeType, byte[] content) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("filename", filename);
        if (mimeType != null) {
            info.put("mimetype", mimeType);
        }
        return new Variable("File", content, info);
    }

    TypedValue toMessage() {
        TypedValue.Builder message = TypedValue.newBuilder();
        if (type != null) {
            message.setType(type);
        }
        if (value != null || type != null) {
            message.setValue(WireValues.pack(value));
        }
        valueInfo.forEach((k, v) -> message.putValueInfo(k, WireValues.pack(v)));
        return message.build();
    }

    static Variable fromMessage(TypedValue message) {
        Map<String, Object> info = new LinkedHashMap<>();
        message.getValueInfoMap().forEach((k, v) -> info.put(k, WireValues.unpack(v)));
        return new Variable(
                message.getType().isEmpty() ? null : message.getType(),
                message.hasValue() ? WireValues.unpack(message.getValue()) : null,
                info);
    }

    @Override
    public String toString() {
        // the value can be process data: it is not printed
        return "Variable[type=" + type + "]";
    }
}
