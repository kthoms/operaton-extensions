/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import java.util.List;
import java.util.Map;

/**
 * JSON of the Admin REST API, read into plain maps, lists, texts, numbers and booleans and written from
 * them, with Jackson. Nesting deeper than {@value #MAX_DEPTH} levels and trailing content fail with a
 * {@link KeycloakAdminException} whose message never quotes the text (it can hold user data). Thread-safe:
 * the configured {@link ObjectMapper} is.
 */
public final class Json {

    /** The deepest nesting accepted when reading; Keycloak's representations need fewer than ten levels. */
    public static final int MAX_DEPTH = 64;

    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_DEPTH)
                            .build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private Json() {}

    /**
     * Reads any JSON value.
     *
     * @param what names the text in the message, for example {@code the answer of GET /users}
     */
    public static Object read(String text, String what) {
        try {
            return MAPPER.readValue(text, Object.class);
        } catch (JsonProcessingException e) {
            // the parser's message quotes the text: keep only its kind
            throw new KeycloakAdminException(what + " is not valid JSON or nests deeper than " + MAX_DEPTH + " levels ("
                    + e.getClass().getSimpleName() + ")");
        }
    }

    /** Reads a JSON object; anything else fails. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> readObject(String text, String what) {
        if (read(text, what) instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new KeycloakAdminException(what + " is not a JSON object");
    }

    /** Reads a JSON array; anything else fails. */
    public static List<?> readArray(String text, String what) {
        if (read(text, what) instanceof List<?> list) {
            return list;
        }
        throw new KeycloakAdminException(what + " is not a JSON array");
    }

    /** Writes maps, lists, texts, numbers, booleans and {@code null} as JSON. */
    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new KeycloakAdminException(
                    "Cannot write a value as JSON (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
