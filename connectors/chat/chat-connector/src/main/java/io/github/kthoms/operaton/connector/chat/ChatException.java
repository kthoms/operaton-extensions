/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

/**
 * A chat call cannot be made: invalid configuration, invalid call parameters, or a transport
 * failure. Messages never contain tokens or webhook URLs.
 */
public class ChatException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ChatException(String message) {
        super(message);
    }

    public ChatException(String message, Throwable cause) {
        super(message, cause);
    }
}
