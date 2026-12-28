/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

/** How the data blob of a record is interpreted for mappings. */
public enum BodyFormat {
    /** UTF-8 text holding a JSON document; {@code $.path} sources are available. */
    JSON,
    /** Opaque UTF-8 text; only {@code body} (the whole text) is available. */
    TEXT,
    /** Binary data: {@code body} is the Base64 text of the blob; no JSON sources. */
    BASE64
}
