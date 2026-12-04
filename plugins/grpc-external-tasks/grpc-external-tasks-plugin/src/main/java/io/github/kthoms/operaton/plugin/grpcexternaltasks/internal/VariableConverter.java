/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-grpc-external-task (Apache-2.0),
 * at commit 5577280: toMessage from core/src/main/java/org/camunda/bpm/grpc/core/VariableUtils.java
 * (fromTypedValue) and toEngine from starter/src/main/java/org/camunda/bpm/spring/boot/starter/grpc/externaltask/
 * ExternalTaskServiceGrpc.java (fromTypedValueFields, toTypedValue). Changed: Operaton packages, REST-style
 * capitalised type names, file content never sent, numbers converted only when they fit (range checked),
 * OBJECT values only for allowed classes and never as Java serialization, maps and lists need the type Json,
 * dates in UTC, errors that name the variable and never contain a value.
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.type.FileValueType;
import org.operaton.bpm.engine.variable.type.PrimitiveValueType;
import org.operaton.bpm.engine.variable.type.SerializableValueType;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.type.ValueTypeResolver;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.SerializableValue;

/**
 * Converts between the engine's typed variables and the {@code TypedValue} messages.
 *
 * <p>Outbound, a variable is sent with its type name as the REST API spells it ({@code String},
 * {@code Json}, {@code Object}), its value info, and, for serializable types, its serialized value; the
 * content of a file is never sent (see {@code GetBinaryVariable}). Inbound, the type is resolved through the
 * engine's {@link ValueTypeResolver}, numbers are converted only when the value fits the type, and OBJECT
 * values are accepted only for an allowed class and never as Java serialization. Messages of the failures
 * name the variable and the problem, never the value.
 */
public class VariableConverter {

    private static final String JAVA_SERIALIZATION = Variables.SerializationDataFormats.JAVA.getName();

    private final ValueTypeResolver types;
    private final Set<String> allowedObjectTypes;

    public VariableConverter(ValueTypeResolver types, Set<String> allowedObjectTypes) {
        this.types = types;
        this.allowedObjectTypes = Set.copyOf(allowedObjectTypes);
    }

    /** The variables of a task as messages; fails with the name of the first variable that cannot be sent. */
    public Map<String, TypedValue> toMessages(VariableMap variables) {
        Map<String, TypedValue> result = new LinkedHashMap<>();
        for (String name : variables.keySet()) {
            try {
                result.put(name, toMessage(variables.getValueTyped(name)));
            } catch (RuntimeException e) {
                throw new VariableEncodingException(name, e);
            }
        }
        return result;
    }

    /** A variable that cannot be represented as a message. */
    public static final class VariableEncodingException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String variableName;

        VariableEncodingException(String variableName, Throwable cause) {
            super(
                    "variable '" + variableName + "' cannot be sent over gRPC: "
                            + cause.getClass().getSimpleName(),
                    cause);
            this.variableName = variableName;
        }

        public String variableName() {
            return variableName;
        }
    }

    TypedValue toMessage(org.operaton.bpm.engine.variable.value.TypedValue typed) {
        TypedValue.Builder message = TypedValue.newBuilder();
        ValueType type = typed.getType();
        if (type != null) {
            message.setType(capitalize(type.getName()));
            for (Map.Entry<String, Object> info : type.getValueInfo(typed).entrySet()) {
                message.putValueInfo(info.getKey(), WireValues.pack(info.getValue()));
            }
        }
        if (typed instanceof SerializableValue serializable) {
            message.setValue(WireValues.pack(serializable.getValueSerialized()));
        } else if (typed instanceof FileValue) {
            // the content stays on the server until it is asked for
        } else {
            message.setValue(WireValues.pack(typed.getValue()));
        }
        return message.build();
    }

    /** The variables of a request as engine values; fails with INVALID_ARGUMENT naming the variable. */
    public VariableMap toEngine(Map<String, TypedValue> messages, String field) {
        VariableMap result = Variables.createVariables();
        for (Map.Entry<String, TypedValue> entry : messages.entrySet()) {
            String name = entry.getKey();
            if (name.isEmpty()) {
                throw RequestException.invalid(field + " contains a variable without a name");
            }
            result.putValueTyped(name, toEngine(name, entry.getValue(), field));
        }
        return result;
    }

    private org.operaton.bpm.engine.variable.value.TypedValue toEngine(String name, TypedValue message, String field) {
        String where = field + "['" + name + "']";
        Object value;
        Map<String, Object> info = new HashMap<>();
        try {
            value = message.hasValue() ? WireValues.unpack(message.getValue()) : null;
            for (Map.Entry<String, com.google.protobuf.Any> e :
                    message.getValueInfoMap().entrySet()) {
                info.put(e.getKey(), WireValues.unpack(e.getValue()));
            }
        } catch (IllegalArgumentException e) {
            throw RequestException.invalid(where + ": " + e.getMessage());
        }
        boolean isTransient = Boolean.TRUE.equals(info.get(ValueType.VALUE_INFO_TRANSIENT));
        if (message.getType().isEmpty()) {
            if (value instanceof Map || value instanceof List) {
                throw RequestException.invalid(where + ": a map or list needs the type Json with a serialized value");
            }
            return value == null ? Variables.untypedNullValue(isTransient) : Variables.untypedValue(value, isTransient);
        }
        ValueType type = types.typeForName(uncapitalize(message.getType()));
        if (type == null) {
            throw RequestException.invalid(where + ": the value type is unknown to the engine");
        }
        if (type.isAbstract()) {
            throw RequestException.invalid(where + ": the value type is abstract");
        }
        try {
            if (type instanceof PrimitiveValueType primitive) {
                return type.createValue(primitiveValue(primitive, value, where), info);
            }
            if (type instanceof SerializableValueType serializable) {
                if (value != null && !(value instanceof String)) {
                    throw RequestException.invalid(where + ": a serialized value must be a String");
                }
                if (type.getName().equals(ValueType.OBJECT.getName())) {
                    checkObject(info, where);
                }
                return serializable.createValueFromSerialized((String) value, info);
            }
            if (type instanceof FileValueType) {
                return type.createValue(fileContent(value, where), info);
            }
            return type.createValue(value, info);
        } catch (RequestException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RequestException(
                    io.grpc.Status.Code.INVALID_ARGUMENT, where + ": the value does not fit its type", e);
        }
    }

    private void checkObject(Map<String, Object> info, String where) {
        Object format = info.get(SerializableValueType.VALUE_INFO_SERIALIZATION_DATA_FORMAT);
        if (format == null || JAVA_SERIALIZATION.equals(format)) {
            throw RequestException.invalid(where + ": an Object needs a serializationDataFormat other than "
                    + "Java serialization (for example application/json)");
        }
        Object className = info.get(SerializableValueType.VALUE_INFO_OBJECT_TYPE_NAME);
        if (!(className instanceof String name) || !allowedObjectTypes.contains(name)) {
            throw RequestException.invalid(
                    where + ": the objectTypeName is not in the allowed object types of the server");
        }
    }

    private static Object primitiveValue(PrimitiveValueType type, Object value, String where) {
        if (value == null) {
            return null;
        }
        Class<?> javaType = type.getJavaType();
        try {
            if (javaType == String.class && value instanceof String) {
                return value;
            }
            if (javaType == Boolean.class && value instanceof Boolean) {
                return value;
            }
            if (javaType == byte[].class && value instanceof byte[]) {
                return value;
            }
            if (javaType == java.util.Date.class && value instanceof String s) {
                return WireValues.parseDate(s);
            }
            if (value instanceof Number number) {
                if (javaType == Double.class) {
                    return number.doubleValue();
                }
                if (javaType == Long.class && isIntegral(number)) {
                    return number.longValue();
                }
                if (javaType == Integer.class && isIntegral(number)) {
                    return Math.toIntExact(number.longValue());
                }
                if (javaType == Short.class && isIntegral(number)) {
                    long l = number.longValue();
                    if (l < Short.MIN_VALUE || l > Short.MAX_VALUE) {
                        throw new ArithmeticException();
                    }
                    return (short) l;
                }
            }
        } catch (ArithmeticException | DateTimeParseException e) {
            throw RequestException.invalid(where + ": the value does not fit the type " + type.getName());
        }
        throw RequestException.invalid(where + ": the value has the wrong kind for the type " + type.getName());
    }

    private static boolean isIntegral(Number number) {
        return number instanceof Integer || number instanceof Long || number instanceof Short || number instanceof Byte;
    }

    private static Object fileContent(Object value, String where) {
        if (value instanceof String s) {
            try {
                return Base64.getDecoder().decode(s);
            } catch (IllegalArgumentException e) {
                throw RequestException.invalid(where + ": the file content is not valid Base64");
            }
        }
        if (value == null || value instanceof byte[]) {
            return value;
        }
        throw RequestException.invalid(where + ": the file content must be bytes or a Base64 String");
    }

    static String capitalize(String name) {
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    static String uncapitalize(String name) {
        return name.isEmpty() ? name : Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }
}
