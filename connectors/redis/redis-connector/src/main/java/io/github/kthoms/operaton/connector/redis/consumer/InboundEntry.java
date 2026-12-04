/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.redis.internal.Values;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A stream entry, the input of the mappings: the stream, the entry id and the fields (all UTF-8 text). Not
 * thread-safe (one entry is handled by one thread).
 */
public final class InboundEntry {

    private final String stream;
    private final String id;
    private final Map<String, String> fields;
    private ObjectNode fieldsJson;

    public InboundEntry(String stream, String id, Map<String, String> fields) {
        this.stream = stream;
        this.id = id;
        this.fields = Map.copyOf(new LinkedHashMap<>(fields));
    }

    public String stream() {
        return stream;
    }

    /** The entry id, {@code <milliseconds>-<sequence>}. */
    public String id() {
        return id;
    }

    public Map<String, String> fields() {
        return fields;
    }

    /** The field as text; {@code null} when absent. */
    public String field(String name) {
        return fields.get(name);
    }

    /** The creation time in epoch milliseconds, the first part of the id. */
    public Long timestamp() {
        int dash = id.indexOf('-');
        try {
            return Long.valueOf(dash < 0 ? id : id.substring(0, dash));
        } catch (NumberFormatException e) {
            throw new MappingException("entry %s has an id that is not <millis>-<sequence>".formatted(describe()), e);
        }
    }

    /** {@code stream@id}, for log and error messages (never the payload). */
    public String describe() {
        return "%s@%s".formatted(stream, id);
    }

    /** The fields as one JSON object of text values. */
    ObjectNode fieldsJson() {
        if (fieldsJson == null) {
            ObjectNode node = Values.MAPPER.createObjectNode();
            fields.forEach(node::put);
            fieldsJson = node;
        }
        return fieldsJson;
    }

    /**
     * The text of a field parsed as JSON.
     *
     * @throws MappingException when the field is absent, empty or not JSON
     */
    JsonNode fieldAsJson(String name) {
        String text = fields.get(name);
        if (text == null || text.isBlank()) {
            throw new MappingException("entry %s: field '%s' is %s, not JSON"
                    .formatted(describe(), name, text == null ? "absent" : "empty"));
        }
        try {
            JsonNode node = Values.MAPPER.readTree(text);
            if (node == null) {
                throw new MappingException("entry %s: field '%s' is empty, not JSON".formatted(describe(), name));
            }
            return node;
        } catch (JsonProcessingException e) {
            // the parser's message quotes the offending text: only the position goes into the message (never the
            // payload)
            var where = e.getLocation();
            throw new MappingException(
                    "entry %s: field '%s' is not valid JSON (line %d, column %d)"
                            .formatted(
                                    describe(),
                                    name,
                                    where == null ? -1 : where.getLineNr(),
                                    where == null ? -1 : where.getColumnNr()),
                    e);
        }
    }
}
