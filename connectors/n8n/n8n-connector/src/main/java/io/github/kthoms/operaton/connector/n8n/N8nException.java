/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

/**
 * An n8n call cannot be made: invalid configuration, invalid call parameters or a transport
 * failure. Messages never contain the api-key, the webhook header value or payloads.
 */
public class N8nException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public N8nException(String message) {
        super(message);
    }

    public N8nException(String message, Throwable cause) {
        super(message, cause);
    }
}
