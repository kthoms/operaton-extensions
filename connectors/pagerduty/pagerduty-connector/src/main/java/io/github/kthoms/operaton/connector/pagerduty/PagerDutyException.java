/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

/**
 * A PagerDuty call cannot be made: invalid configuration, invalid call parameters or a transport
 * failure. Messages never contain the routing key or event payloads.
 */
public class PagerDutyException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PagerDutyException(String message) {
        super(message);
    }

    public PagerDutyException(String message, Throwable cause) {
        super(message, cause);
    }
}
