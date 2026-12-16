/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

/**
 * A Zendesk call cannot be made or its answer cannot be used: invalid configuration, invalid call
 * parameters, an answer that lacks what the operation needs, or a transport failure. Messages
 * never contain credentials or data of the tickets (subjects, comments, names).
 */
public class ZendeskException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ZendeskException(String message) {
        super(message);
    }

    public ZendeskException(String message, Throwable cause) {
        super(message, cause);
    }
}
