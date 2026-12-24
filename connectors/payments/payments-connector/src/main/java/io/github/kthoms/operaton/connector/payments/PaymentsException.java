/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an Payments operation or of its configuration. Messages name the operation and
 * the identifiers involved; secrets, tokens and the free text of the provider's answers never appear in them.
 */
public class PaymentsException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public PaymentsException(String message) {
        super(message);
    }

    public PaymentsException(String message, Throwable cause) {
        super(message, cause);
    }
}
