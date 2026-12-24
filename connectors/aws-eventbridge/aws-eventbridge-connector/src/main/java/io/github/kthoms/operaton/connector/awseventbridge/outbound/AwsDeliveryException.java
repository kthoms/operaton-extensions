/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;

/**
 * Events could not be put or a schedule could not be created. The message names the operation, the AWS error code and
 * the request id, never the event, never text from AWS. A failed {@code PutEvents} call that was partly accepted
 * carries what was accepted ({@link #result()}).
 */
public class AwsDeliveryException extends AwsEventbridgeException {

    private static final long serialVersionUID = 1L;

    private final transient PutEventsResult result;

    public AwsDeliveryException(String message, Throwable cause) {
        this(message, cause, null);
    }

    public AwsDeliveryException(String message, Throwable cause, PutEventsResult result) {
        super(message, cause);
        this.result = result;
    }

    /** What EventBridge accepted of a partly failed {@code PutEvents} call; {@code null} for every other failure. */
    public PutEventsResult result() {
        return result;
    }
}
