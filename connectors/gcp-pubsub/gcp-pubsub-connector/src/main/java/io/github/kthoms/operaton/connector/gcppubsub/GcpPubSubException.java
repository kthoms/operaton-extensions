/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

/**
 * A configuration or connection problem of the Google Cloud Pub/Sub connector: an invalid connection, an unknown
 * connection name, a missing topic or subscription. Unchecked: it reaches the engine as a failed job.
 */
public class GcpPubSubException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GcpPubSubException(String message) {
        super(message);
    }

    public GcpPubSubException(String message, Throwable cause) {
        super(message, cause);
    }
}
