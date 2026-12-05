/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * A delivery with its body interpreted: the structured view that {@link ValueSource}s read from. Immutable.
 */
public final class ParsedRequest {

    // thread-safe once configured, and never reconfigured
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private final WebhookRequest request;
    private final Instant received;
    private final JsonNode json;

    private ParsedRequest(WebhookRequest request, Instant received, JsonNode json) {
        this.request = request;
        this.received = received;
        this.json = json;
    }

    /**
     * Interprets the body of a delivery.
     *
     * @param request the delivery
     * @param format how to read the body; {@code AUTO} decides from the content type
     * @param needsJson whether any source of the route reads the body as JSON
     * @param received when the delivery arrived
     * @throws RequestRejectedException 422 for a malformed JSON or form body, 415 when JSON is needed but the body is
     *     raw
     */
    public static ParsedRequest parse(WebhookRequest request, BodyFormat format, boolean needsJson, Instant received) {
        Objects.requireNonNull(received, "received");
        BodyFormat effective = format == BodyFormat.AUTO ? detect(request.mediaType()) : format;
        if (effective == BodyFormat.RAW) {
            if (needsJson) {
                throw new RequestRejectedException(
                        415,
                        "unsupported_content_type",
                        "the route reads JSON fields, but the content type is '%s'; send application/json or application/x-www-form-urlencoded"
                                .formatted(request.mediaType()));
            }
            return new ParsedRequest(request, received, null);
        }
        if (request.body().length == 0) {
            return new ParsedRequest(request, received, null);
        }
        return switch (effective) {
            case JSON -> new ParsedRequest(request, received, readJson(request));
            case FORM -> new ParsedRequest(request, received, readForm(request));
            default -> throw new IllegalStateException("unreachable body format " + effective);
        };
    }

    private static BodyFormat detect(String mediaType) {
        if (mediaType == null) {
            return BodyFormat.RAW;
        }
        if (mediaType.equals("application/json") || mediaType.endsWith("+json")) {
            return BodyFormat.JSON;
        }
        if (mediaType.equals("application/x-www-form-urlencoded")) {
            return BodyFormat.FORM;
        }
        return BodyFormat.RAW;
    }

    /**
     * Describes a JSON failure without the parser's text: Jackson quotes a fragment of the input in its
     * messages, and a payload may hold secrets. Only the exception class and the line and column are named.
     */
    static String describeJsonError(IOException e) {
        StringBuilder text = new StringBuilder(e.getClass().getSimpleName());
        if (e instanceof JsonProcessingException jackson) {
            JsonLocation at = jackson.getLocation();
            if (at != null && at.getLineNr() >= 0) {
                text.append(" at line ")
                        .append(at.getLineNr())
                        .append(", column ")
                        .append(at.getColumnNr());
            }
        }
        return text.toString();
    }

    private static JsonNode readJson(WebhookRequest request) {
        try {
            return MAPPER.readTree(request.body());
        } catch (IOException e) {
            throw new RequestRejectedException(
                    422, "invalid_json", "the body is not valid JSON: " + describeJsonError(e));
        }
    }

    private static JsonNode readForm(WebhookRequest request) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        try {
            for (String pair : request.bodyText().split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                JsonNode existing = fields.get(name);
                if (existing == null) {
                    fields.put(name, value);
                } else if (existing.isArray()) {
                    ((ArrayNode) existing).add(value);
                } else {
                    fields.putArray(name).add(existing.asText()).add(value);
                }
            }
        } catch (IllegalArgumentException e) {
            throw new RequestRejectedException(
                    422, "invalid_form", "the form body has a malformed percent escape", Map.of(), e);
        }
        return fields;
    }

    /** The delivery. */
    public WebhookRequest request() {
        return request;
    }

    /** When the delivery arrived. */
    public Instant received() {
        return received;
    }

    /** The body as a JSON tree (a form as a flat object); {@code null} for a raw or empty body. */
    public JsonNode json() {
        return json;
    }
}
