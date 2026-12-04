/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;

/** A message could not be sent to Pub/Sub. The message never contains the payload. */
public class GcpDeliveryException extends GcpPubSubException {

    private static final long serialVersionUID = 1L;

    public GcpDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
