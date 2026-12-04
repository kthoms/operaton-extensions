/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

/** How the SQS message body is wrapped. */
public enum MessageEnvelope {
    /** The body is the payload: a message sent to the queue directly, or SNS raw message delivery. */
    RAW,
    /**
     * The body is the JSON notification that SNS wraps the message in (no raw message delivery): the payload is its
     * {@code Message}, its {@code MessageAttributes} are available as attributes and {@code sns:*} sources as
     * metadata.
     */
    SNS
}
