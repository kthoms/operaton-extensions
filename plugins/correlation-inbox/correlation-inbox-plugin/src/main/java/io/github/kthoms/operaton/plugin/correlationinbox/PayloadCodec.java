/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads and writes the payload column: correlation keys and variables as JSON, each value with its type,
 * so that an {@code Integer} comes back as an {@code Integer} and a {@code Long} as a {@code Long} (the
 * engine matches variable values by type). Keys are written sorted: equal payloads give equal text.
 * Stateless and thread-safe.
 */
final class PayloadCodec {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final int VERSION = 1;

    record Payload(Map<String, Object> correlationKeys, Map<String, Object> variables) {}

    private PayloadCodec() {}

    static void requireSupported(String what, String name, Object value) {
        if (value == null
                || value instanceof String
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Boolean
                || value instanceof Date) {
            return;
        }
        if (value instanceof Double d && Double.isFinite(d)) {
            return;
        }
        throw new IllegalArgumentException("The " + what + " '" + name + "' has the unsupported value "
                + (value instanceof Double ? "(not finite) " : "of type ")
                + value.getClass().getName()
                + "; supported are String, Integer, Long, finite Double, Boolean, Date and null");
    }

    static String encode(Map<String, Object> correlationKeys, Map<String, Object> variables) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("version", VERSION);
        root.set("keys", encodeMap(correlationKeys));
        root.set("variables", encodeMap(variables));
        try {
            return MAPPER.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new CorrelationInboxException("Cannot write the correlation inbox payload as JSON", e);
        }
    }

    static Payload decode(String entryId, String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new CorrelationInboxException(
                    "The payload of the correlation inbox entry " + entryId
                            + " is not valid JSON; the table was changed by something else",
                    e);
        }
        int version = root.path("version").asInt(-1);
        if (version != VERSION) {
            throw new CorrelationInboxException("The payload of the correlation inbox entry " + entryId
                    + " has the version " + version + ", this plugin reads version " + VERSION);
        }
        return new Payload(decodeMap(entryId, root.get("keys")), decodeMap(entryId, root.get("variables")));
    }

    private static ObjectNode encodeMap(Map<String, Object> values) {
        ObjectNode node = MAPPER.createObjectNode();
        new TreeMap<>(values).forEach((name, value) -> node.set(name, encodeValue(name, value)));
        return node;
    }

    private static ObjectNode encodeValue(String name, Object value) {
        requireSupported("value", name, value);
        ObjectNode node = MAPPER.createObjectNode();
        if (value == null) {
            node.put("t", "null").putNull("v");
        } else if (value instanceof String s) {
            node.put("t", "string").put("v", s);
        } else if (value instanceof Integer i) {
            node.put("t", "integer").put("v", i);
        } else if (value instanceof Long l) {
            node.put("t", "long").put("v", l);
        } else if (value instanceof Double d) {
            node.put("t", "double").put("v", d);
        } else if (value instanceof Boolean b) {
            node.put("t", "boolean").put("v", b);
        } else {
            node.put("t", "date").put("v", ((Date) value).getTime());
        }
        return node;
    }

    private static Map<String, Object> decodeMap(String entryId, JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new CorrelationInboxException(
                    "The payload of the correlation inbox entry " + entryId + " lacks a keys or variables object");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        node.fields().forEachRemaining(field -> {
            JsonNode typed = field.getValue();
            String type = typed.path("t").asText();
            JsonNode v = typed.get("v");
            values.put(
                    field.getKey(),
                    switch (type) {
                        case "null" -> null;
                        case "string" -> v.asText();
                        case "integer" -> v.asInt();
                        case "long" -> v.asLong();
                        case "double" -> v.asDouble();
                        case "boolean" -> v.asBoolean();
                        case "date" -> new Date(v.asLong());
                        default ->
                            throw new CorrelationInboxException("The payload of the correlation inbox entry " + entryId
                                    + " has the unknown type '" + type + "' for '" + field.getKey() + "'");
                    });
        });
        return values;
    }
}
