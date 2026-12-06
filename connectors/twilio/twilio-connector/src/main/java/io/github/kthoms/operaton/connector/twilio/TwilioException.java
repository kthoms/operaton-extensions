/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a Twilio operation or of its configuration. Messages name the
 * operation and the identifiers involved; credentials never appear in them and phone numbers are
 * masked.
 */
public class TwilioException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public TwilioException(String message) {
        super(message);
    }

    public TwilioException(String message, Throwable cause) {
        super(message, cause);
    }
}
