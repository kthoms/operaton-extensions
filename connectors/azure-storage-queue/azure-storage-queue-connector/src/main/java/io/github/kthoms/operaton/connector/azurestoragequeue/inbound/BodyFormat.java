/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

/** How the message body is interpreted for mappings. */
public enum BodyFormat {
    /** A JSON document; {@code $.path} sources are available. */
    JSON,
    /** Opaque text; only {@code body} (the whole text) is available. */
    TEXT
}
