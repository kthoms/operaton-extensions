/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

/**
 * A Salesforce call cannot be made: invalid configuration, invalid call parameters, a credentials
 * problem or a transport failure. Messages never contain secrets, tokens or record data.
 */
public class SalesforceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SalesforceException(String message) {
        super(message);
    }

    public SalesforceException(String message, Throwable cause) {
        super(message, cause);
    }
}
