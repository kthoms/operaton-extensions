/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes JSON with Jackson: GraphQL requests and answers, JSON text parameters and the {@code
 * ...Json} results. Decimal numbers read as {@link java.math.BigDecimal} (an amount keeps its digits),
 * nesting deeper than {@value #MAX_DEPTH} levels and numbers longer than 1000 characters are refused,
 * duplicate keys fail. Messages never quote the text. Not API; thread-safe (the mapper is configured once
 * and never changed).
 */
final class Json {

    /** The deepest nesting accepted in an answer or a JSON text parameter. */
    static final int MAX_DEPTH = 64;

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private static final ObjectMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_DEPTH)
                            .maxNumberLength(1000)
                            .build())
                    .build())
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private Json() {}

    /**
     * Parses a JSON object.
     *
     * @throws ShopifyException when the text is not exactly one JSON object
     */
    static Map<String, Object> readObject(String text) {
        Object value = read(text);
        if (!(value instanceof Map<?, ?>)) {
            throw new ShopifyException("the JSON text is not an object");
        }
        return castMap(value);
    }

    /**
     * Parses any JSON value: maps, lists, texts, numbers, booleans and {@code null}.
     *
     * @throws ShopifyException when the text is not exactly one JSON value; the message names the problem
     *     class, never the text
     */
    static Object read(String text) {
        try {
            if (text.isBlank()) {
                throw new ShopifyException("the JSON text is empty");
            }
            String trimmed = text.trim();
            if (trimmed.startsWith("{")) {
                return MAPPER.readValue(trimmed, MAP);
            }
            return MAPPER.readValue(trimmed, Object.class);
        } catch (JsonProcessingException e) {
            // Jackson's message quotes the input: keep only the type, never chain the cause
            throw new ShopifyException(
                    "the JSON text is not valid (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Writes a value (maps, lists, texts, numbers, booleans, {@code null}) as compact JSON. */
    static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new ShopifyException(
                    "Cannot write a value as JSON: " + e.getClass().getSimpleName(), e);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Object map) {
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    static List<Object> castList(Object list) {
        return (List<Object>) list;
    }
}
