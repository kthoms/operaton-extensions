/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramException;

/**
 * An update cannot be handled and trying again will not change that (a route maps a value the update does not carry,
 * several waiting instances match a correlation). The update is dropped and the failure logged at ERROR.
 */
public class UpdateRejectedException extends TelegramException {

    private static final long serialVersionUID = 1L;

    public UpdateRejectedException(String message) {
        super(message);
    }

    public UpdateRejectedException(String message, Throwable cause) {
        super(message, cause);
    }
}
