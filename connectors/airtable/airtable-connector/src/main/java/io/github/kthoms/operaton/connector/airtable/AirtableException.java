/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

/**
 * An Airtable call cannot be made: invalid configuration, invalid call parameters, a credentials
 * problem or a transport failure. Messages never contain the access token or record data.
 */
public class AirtableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AirtableException(String message) {
        super(message);
    }

    public AirtableException(String message, Throwable cause) {
        super(message, cause);
    }
}
