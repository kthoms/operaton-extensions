/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

/** The CloudEvents HTTP protocol binding mode an event is sent in. */
public enum EncodingMode {
    /** Binary content mode: attributes in {@code ce-*} headers, the data is the HTTP body. Default. */
    BINARY,
    /** Structured content mode: the whole event is one JSON document, {@code application/cloudevents+json}. */
    STRUCTURED
}
