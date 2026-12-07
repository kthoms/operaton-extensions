/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.callback;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A delivery-status callback as received over HTTP, independent of the web stack.
 *
 * @param config the provider configuration named in the path
 * @param method the HTTP method
 * @param headers the headers, names in lower case
 * @param rawQuery the query string exactly as received (still percent-encoded), or {@code null}
 * @param body the raw request body as UTF-8 text, empty when there is none
 */
public record CallbackRequest(
        String config, String method, Map<String, List<String>> headers, String rawQuery, String body) {

    public CallbackRequest {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(method, "method");
        Map<String, List<String>> lower = new LinkedHashMap<>();
        Objects.requireNonNull(headers, "headers")
                .forEach((name, values) -> lower.computeIfAbsent(name.toLowerCase(Locale.ROOT), n -> new ArrayList<>())
                        .addAll(values));
        lower.replaceAll((name, values) -> List.copyOf(values));
        headers = Map.copyOf(lower);
        body = body == null ? "" : body;
    }

    /** The first value of a header (case-insensitive), or {@code null}. */
    public String header(String name) {
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    /** The media type of the body without parameters, in lower case, or {@code ""}. */
    public String mediaType() {
        String contentType = header("Content-Type");
        if (contentType == null) {
            return "";
        }
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon))
                .trim()
                .toLowerCase(Locale.ROOT);
    }
}
