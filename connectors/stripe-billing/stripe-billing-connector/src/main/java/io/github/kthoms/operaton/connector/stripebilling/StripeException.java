/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a Stripe operation or of its configuration. Messages name the
 * operation and the identifiers involved; API keys never appear in them.
 */
public class StripeException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public StripeException(String message) {
        super(message);
    }

    public StripeException(String message, Throwable cause) {
        super(message, cause);
    }
}
