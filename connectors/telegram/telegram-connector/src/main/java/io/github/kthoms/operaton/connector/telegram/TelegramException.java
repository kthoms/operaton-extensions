/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

/**
 * A Telegram call cannot be made or an update cannot be handled: invalid configuration, invalid call
 * parameters, or a transport failure. Messages never contain the bot token.
 */
public class TelegramException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TelegramException(String message) {
        super(message);
    }

    public TelegramException(String message, Throwable cause) {
        super(message, cause);
    }
}
