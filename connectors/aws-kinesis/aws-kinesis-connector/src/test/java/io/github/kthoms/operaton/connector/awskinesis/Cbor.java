/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import com.sun.net.httpserver.HttpExchange;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Just enough CBOR (what the Kinesis API speaks, application/x-amz-cbor-1.1) to answer the SDK from a stub server:
 * maps, lists, text, byte strings and non-negative integers.
 */
public final class Cbor {

    private Cbor() {}

    /** Answers the exchange with a CBOR body and, for an error, its error type. */
    public static void reply(HttpExchange exchange, int status, String errorType, Map<String, Object> body)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        encode(out, body);
        byte[] bytes = out.toByteArray();
        exchange.getResponseHeaders().add("Content-Type", "application/x-amz-cbor-1.1");
        if (errorType != null) {
            exchange.getResponseHeaders().add("x-amzn-ErrorType", errorType);
        }
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void encode(ByteArrayOutputStream out, Object value) {
        if (value instanceof Map<?, ?> map) {
            head(out, 5, map.size());
            map.forEach((k, v) -> {
                encode(out, k);
                encode(out, v);
            });
        } else if (value instanceof List<?> list) {
            head(out, 4, list.size());
            list.forEach(v -> encode(out, v));
        } else if (value instanceof String text) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            head(out, 3, bytes.length);
            out.writeBytes(bytes);
        } else if (value instanceof byte[] bytes) {
            head(out, 2, bytes.length);
            out.writeBytes(bytes);
        } else if (value instanceof Integer number) {
            head(out, 0, number);
        } else {
            throw new IllegalArgumentException("not encodable in this stub: " + value);
        }
    }

    private static void head(ByteArrayOutputStream out, int type, int length) {
        if (length < 24) {
            out.write((type << 5) | length);
        } else if (length < 256) {
            out.write((type << 5) | 24);
            out.write(length);
        } else {
            out.write((type << 5) | 25);
            out.write(length >> 8);
            out.write(length & 0xff);
        }
    }
}
