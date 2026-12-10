/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

/**
 * A ServiceNow call cannot be made: invalid configuration, invalid call parameters, a credentials
 * problem or a transport failure. Messages never contain secrets, tokens or record data.
 */
public class ServiceNowException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ServiceNowException(String message) {
        super(message);
    }

    public ServiceNowException(String message, Throwable cause) {
        super(message, cause);
    }
}
