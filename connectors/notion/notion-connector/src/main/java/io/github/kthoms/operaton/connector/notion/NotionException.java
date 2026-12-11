/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

/**
 * A Notion call cannot be made: invalid configuration, invalid call parameters, a credentials
 * problem or a transport failure. Messages never contain secrets, tokens or record data.
 */
public class NotionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NotionException(String message) {
        super(message);
    }

    public NotionException(String message, Throwable cause) {
        super(message, cause);
    }
}
