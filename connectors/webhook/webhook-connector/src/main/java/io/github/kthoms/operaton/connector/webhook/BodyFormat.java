/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

/** How the body of a delivery is interpreted, which decides whether JSON-path sources ({@code $.a.b}) can be used. */
public enum BodyFormat {
    /** Decided per delivery from the {@code Content-Type}: JSON, form-urlencoded, otherwise raw. */
    AUTO,
    /** A JSON document, whatever the content type says; malformed JSON is a 422. */
    JSON,
    /** {@code application/x-www-form-urlencoded}; the fields are addressed like a flat JSON object ({@code $.name}). */
    FORM,
    /** Opaque text or bytes: only {@code body}, headers, query and constants can be mapped. */
    RAW
}
