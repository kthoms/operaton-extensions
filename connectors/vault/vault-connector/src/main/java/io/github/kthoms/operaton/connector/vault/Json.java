/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The one JSON mapper of the connector: Jackson with a nesting limit of {@value #MAX_DEPTH}, so a
 * hostile answer fails with {@link VaultConnectorException} instead of a {@code StackOverflowError}. Parser
 * messages are never passed on: they can quote the input. Thread-safe.
 */
final class Json {

    /** The deepest accepted nesting of a JSON document. */
    static final int MAX_DEPTH = 64;

    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_DEPTH)
                            .build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private Json() {}

    /** Parses a JSON document; {@code what} names it in the message of a failure. */
    static JsonNode read(byte[] json, String what) {
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || node.isMissingNode()) {
                throw new VaultConnectorException(what + " is empty");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new VaultConnectorException(what + " is not valid JSON or nested deeper than " + MAX_DEPTH + " levels"
                    + " (" + e.getClass().getSimpleName() + ")");
        } catch (IOException e) {
            throw new VaultConnectorException(
                    what + " cannot be read (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Parses a JSON object text into a map; {@code what} names it in the message of a failure. */
    static Map<String, Object> readObject(String json, String what) {
        JsonNode node = read(json.getBytes(StandardCharsets.UTF_8), what);
        if (!node.isObject()) {
            throw new VaultConnectorException(what + " is not a JSON object");
        }
        return MAPPER.convertValue(node, MAP);
    }

    /** A JSON node as plain Java values: maps, lists, strings, numbers, booleans and {@code null}. */
    static Object toJava(JsonNode node) {
        return MAPPER.convertValue(node, Object.class);
    }

    /** Writes a request body. */
    static byte[] write(Object value, String what) {
        try {
            return MAPPER.writeValueAsBytes(value);
        } catch (JsonProcessingException e) {
            throw new VaultConnectorException(
                    what + " cannot be written as JSON (" + e.getClass().getSimpleName() + ")");
        }
    }
}
