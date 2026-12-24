/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import java.net.URI;
import java.util.Map;
import java.util.Set;

/** Builders for the HTTP requests of the provider APIs. Not API. */
final class Req {

    private static final String JSON = "application/json";

    private Req() {}

    /** A read: repeated freely. */
    static Http.Request get(URI uri, Map<String, String> headers) {
        return new Http.Request("GET", uri, headers, null, null, true, Set.of(), false);
    }

    /** A write with an idempotency key: the provider answers a repeat with the first result, so it may be retried. */
    static Http.Request post(URI uri, Map<String, String> headers, String json) {
        return new Http.Request("POST", uri, headers, json, JSON, true, Set.of(), true);
    }

    /** A {@code POST} that only asks a question (a verification): repeated freely, no effect. */
    static Http.Request query(URI uri, Map<String, String> headers, String body, String contentType) {
        return new Http.Request("POST", uri, headers, body, contentType, true, Set.of(), false);
    }

    /** A {@code DELETE} with an idempotency key. */
    static Http.Request delete(URI uri, Map<String, String> headers) {
        return new Http.Request("DELETE", uri, headers, null, null, true, Set.of(), true);
    }
}
