/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * An {@code application/x-www-form-urlencoded} request body, for the generated operations that take one. The document the
 * client is generated from has none today; the class keeps the generator's template free of third-party form libraries.
 */
public final class UrlEncodedFormData {

    private final StringJoiner fields = new StringJoiner("&");

    /** Adds a field; name and value are encoded as UTF-8. */
    public UrlEncodedFormData add(String name, String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        fields.add(URLEncoder.encode(name, StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(value, StandardCharsets.UTF_8));
        return this;
    }

    /** The value of the {@code Content-Type} header of the request. */
    public String contentType() {
        return "application/x-www-form-urlencoded";
    }

    /** The body. */
    public HttpRequest.BodyPublisher publisher() {
        return HttpRequest.BodyPublishers.ofString(fields.toString(), StandardCharsets.UTF_8);
    }
}
