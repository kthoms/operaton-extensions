/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/opensearch (internal/JsonValues.java) of this repository; exception type renamed.
 */
package io.github.kthoms.operaton.connector.couchdb.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorException;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;

/**
 * Turns the values of process variables and connector inputs into JSON, and fills {@code {"$param": "name"}}
 * placeholders. A placeholder is replaced by the value as a JSON value, never by text, so a value cannot change the
 * structure of a query. Stateless.
 */
public final class JsonValues {

    public static final ObjectMapper JSON = new ObjectMapper();

    /** For text from the model: trailing text and duplicate keys fail instead of being dropped silently. */
    private static final ObjectMapper STRICT = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private JsonValues() {}

    /**
     * The JSON tree of a value: JSON text, a map, a list, a scalar or a Spin JSON node.
     *
     * @return the tree, or {@code null} when {@code value} is null
     */
    public static JsonNode toNode(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof JsonNode node) {
            return node;
        }
        if (value instanceof CharSequence text) {
            return parse(what, text.toString());
        }
        if (value instanceof Map<?, ?>
                || value instanceof Collection<?>
                || value.getClass().isArray()
                || value instanceof Number
                || value instanceof Boolean) {
            try {
                return JSON.valueToTree(value);
            } catch (IllegalArgumentException e) {
                throw new CouchDbConnectorException("'" + what + "' cannot be converted to JSON: " + e.getMessage(), e);
            }
        }
        if (value.getClass().getName().startsWith("org.operaton.spin.")) {
            // a Spin JSON variable prints as its JSON text
            return parse(what, value.toString());
        }
        throw new CouchDbConnectorException(
                "'" + what + "' must be JSON text, a map, a list or a Spin JSON value, but is "
                        + value.getClass().getName());
    }

    private static JsonNode parse(String what, String text) {
        try {
            return STRICT.readTree(text);
        } catch (JsonProcessingException e) {
            throw new CouchDbConnectorException("'" + what + "' is not valid JSON: " + e.getOriginalMessage(), e);
        }
    }

    /** Like {@link #toNode}, but the value must be a JSON object. */
    public static ObjectNode toObject(String what, Object value, Map<String, Object> placeholders) {
        JsonNode node = toNode(what, value);
        if (node == null) {
            return null;
        }
        JsonNode filled = fill(what, node, placeholders);
        if (!(filled instanceof ObjectNode object)) {
            throw new CouchDbConnectorException("'" + what + "' must be a JSON object, but is " + filled.getNodeType());
        }
        return object;
    }

    /** Like {@link #toNode}, but the value must be a JSON array. */
    public static ArrayNode toArray(String what, Object value, Map<String, Object> placeholders) {
        JsonNode node = toNode(what, value);
        if (node == null) {
            return null;
        }
        JsonNode filled = fill(what, node, placeholders);
        if (!(filled instanceof ArrayNode array)) {
            throw new CouchDbConnectorException("'" + what + "' must be a JSON array, but is " + filled.getNodeType());
        }
        return array;
    }

    /** A copy of {@code node} with every {@code {"$param": "name"}} object replaced by the value of {@code name}. */
    public static JsonNode fill(String what, JsonNode node, Map<String, Object> placeholders) {
        if (node.isObject()) {
            if (node.size() == 1 && node.has("$param")) {
                JsonNode name = node.get("$param");
                if (!name.isTextual()) {
                    throw new CouchDbConnectorException("In '" + what + "': the value of $param must be a name");
                }
                if (!placeholders.containsKey(name.asText())) {
                    throw new CouchDbConnectorException("In '" + what + "': placeholder {\"$param\": \"" + name.asText()
                            + "\"} has no value: give it as an input or in the 'parameters' map (names of connector inputs such as"
                            + " id, rev, key, limit or view cannot be placeholders: use the 'parameters' map)");
                }
                return placeholderValue("parameter '" + name.asText() + "'", placeholders.get(name.asText()));
            }
            ObjectNode copy = JSON.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                copy.set(field.getKey(), fill(what, field.getValue(), placeholders));
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = JSON.createArrayNode();
            for (JsonNode element : node) {
                copy.add(fill(what, element, placeholders));
            }
            return copy;
        }
        return node;
    }

    /**
     * The JSON of a placeholder value. Unlike an input such as {@code query}, a text is a JSON string, never parsed:
     * a value must not be able to change the structure of the query it is put into. To substitute a structure, pass a
     * map or a list.
     */
    private static JsonNode placeholderValue(String what, Object value) {
        if (value instanceof CharSequence text) {
            return JSON.getNodeFactory().textNode(text.toString());
        }
        JsonNode node = toNode(what, value);
        return node == null ? JSON.nullNode() : node;
    }

    /** The names of the {@code {"$param": "name"}} placeholders a tree refers to. */
    public static void collectPlaceholders(JsonNode node, java.util.Set<String> names) {
        if (node.isObject()) {
            if (node.size() == 1 && node.has("$param") && node.get("$param").isTextual()) {
                names.add(node.get("$param").asText());
                return;
            }
            node.fields().forEachRemaining(f -> collectPlaceholders(f.getValue(), names));
        } else if (node.isArray()) {
            node.forEach(e -> collectPlaceholders(e, names));
        }
    }

    /** The plain Java form (maps, lists, scalars) of a JSON tree, for process variables. */
    public static Object toJava(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode() ? null : JSON.convertValue(node, Object.class);
    }
}
