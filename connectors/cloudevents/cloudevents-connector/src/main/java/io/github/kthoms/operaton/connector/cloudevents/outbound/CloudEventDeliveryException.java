/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

/** An event could not be delivered to its target: the receiver refused it, or could not be reached in time. */
public final class CloudEventDeliveryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String target;
    private final int attempts;
    private final int status;

    /**
     * @param target the name of the target
     * @param attempts how many requests were made
     * @param status the last HTTP status, 0 when the receiver never answered
     */
    public CloudEventDeliveryException(String message, String target, int attempts, int status, Throwable cause) {
        super(message, cause);
        this.target = target;
        this.attempts = attempts;
        this.status = status;
    }

    /** The name of the target. */
    public String target() {
        return target;
    }

    /** How many requests were made. */
    public int attempts() {
        return attempts;
    }

    /** The last HTTP status, 0 when the receiver never answered. */
    public int status() {
        return status;
    }
}
