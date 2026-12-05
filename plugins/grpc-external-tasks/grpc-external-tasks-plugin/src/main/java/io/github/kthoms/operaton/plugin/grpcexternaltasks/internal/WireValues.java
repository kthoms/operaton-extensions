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
 * core/src/main/java/org/camunda/bpm/grpc/core/VariableUtils.java at commit 5577280. Changed: package, no
 * engine types (shared by server and client), UTC dates, nesting depth limit, errors that never contain
 * a value.
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import com.google.protobuf.Any;
import com.google.protobuf.BoolValue;
import com.google.protobuf.ByteString;
import com.google.protobuf.BytesValue;
import com.google.protobuf.DoubleValue;
import com.google.protobuf.Empty;
import com.google.protobuf.FloatValue;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.StringValue;
import com.google.protobuf.Timestamp;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ListValue;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.MapValue;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Packs plain Java values into {@link Any} wrappers and back: the value representation of the
 * {@code TypedValue} message. Shared by the server and the client, so it knows nothing of the engine.
 *
 * <p>Supported on the wire: null ({@code Empty}), String, byte[], Boolean, Integer/Short/Byte (Int32),
 * Long, Double, Float, Date (a String in {@link #DATE_PATTERN}, UTC), Map with String keys and List. Every
 * failure names the kind of problem and never contains the value.
 */
public final class WireValues {

    /** The pattern of a Date on the wire. */
    public static final String DATE_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSSZ";

    public static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern(DATE_PATTERN);

    /** Deepest nesting of maps and lists that is packed or unpacked. */
    public static final int MAX_DEPTH = 32;

    private WireValues() {}

    public static Any pack(Object value) {
        return pack(value, 0);
    }

    private static Any pack(Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("a map or list is nested more than " + MAX_DEPTH + " levels deep");
        }
        Message message;
        if (value == null) {
            message = Empty.getDefaultInstance();
        } else if (value instanceof String s) {
            message = StringValue.of(s);
        } else if (value instanceof byte[] b) {
            message = BytesValue.of(ByteString.copyFrom(b));
        } else if (value instanceof Boolean b) {
            message = BoolValue.of(b);
        } else if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            message = Int32Value.of(((Number) value).intValue());
        } else if (value instanceof Long l) {
            message = Int64Value.of(l);
        } else if (value instanceof Double d) {
            message = DoubleValue.of(d);
        } else if (value instanceof Float f) {
            message = FloatValue.of(f);
        } else if (value instanceof Date d) {
            message = StringValue.of(formatDate(d));
        } else if (value instanceof Map<?, ?> map) {
            MapValue.Builder builder = MapValue.newBuilder();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                builder.putValues(String.valueOf(e.getKey()), pack(e.getValue(), depth + 1));
            }
            message = builder.build();
        } else if (value instanceof List<?> list) {
            ListValue.Builder builder = ListValue.newBuilder();
            for (Object element : list) {
                builder.addValues(pack(element, depth + 1));
            }
            message = builder.build();
        } else {
            throw new IllegalArgumentException(
                    "a value of the Java type " + value.getClass().getName() + " cannot be sent over gRPC");
        }
        return Any.pack(message);
    }

    public static Object unpack(Any any) {
        return unpack(any, 0);
    }

    private static Object unpack(Any any, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("a map or list is nested more than " + MAX_DEPTH + " levels deep");
        }
        try {
            if (any.is(Empty.class)) {
                return null;
            }
            if (any.is(StringValue.class)) {
                return any.unpack(StringValue.class).getValue();
            }
            if (any.is(Int32Value.class)) {
                return any.unpack(Int32Value.class).getValue();
            }
            if (any.is(Int64Value.class)) {
                return any.unpack(Int64Value.class).getValue();
            }
            if (any.is(DoubleValue.class)) {
                return any.unpack(DoubleValue.class).getValue();
            }
            if (any.is(FloatValue.class)) {
                return any.unpack(FloatValue.class).getValue();
            }
            if (any.is(BoolValue.class)) {
                return any.unpack(BoolValue.class).getValue();
            }
            if (any.is(BytesValue.class)) {
                return any.unpack(BytesValue.class).getValue().toByteArray();
            }
            if (any.is(MapValue.class)) {
                Map<String, Object> result = new LinkedHashMap<>();
                for (Map.Entry<String, Any> e :
                        any.unpack(MapValue.class).getValuesMap().entrySet()) {
                    result.put(e.getKey(), unpack(e.getValue(), depth + 1));
                }
                return result;
            }
            if (any.is(ListValue.class)) {
                List<Object> result = new ArrayList<>();
                for (Any element : any.unpack(ListValue.class).getValuesList()) {
                    result.add(unpack(element, depth + 1));
                }
                return result;
            }
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("a value is not a well-formed message of its declared type", e);
        }
        throw new IllegalArgumentException("a value has a type that is not supported on the wire");
    }

    public static String formatDate(Date date) {
        return DATE_FORMAT.format(ZonedDateTime.ofInstant(date.toInstant(), ZoneOffset.UTC));
    }

    public static Date parseDate(String value) {
        return Date.from(ZonedDateTime.parse(value, DATE_FORMAT).toInstant());
    }

    public static Timestamp timestamp(Date date) {
        Instant instant = date.toInstant();
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    public static Date date(Timestamp timestamp) {
        return Date.from(Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos()));
    }
}
