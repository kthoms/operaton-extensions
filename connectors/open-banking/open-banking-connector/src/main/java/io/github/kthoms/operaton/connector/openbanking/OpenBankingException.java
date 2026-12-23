/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an Open Banking operation or of its configuration. Messages name the operation and
 * the identifiers involved; secrets, tokens and the free text of the provider's answers never appear in them.
 */
public class OpenBankingException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public OpenBankingException(String message) {
        super(message);
    }

    public OpenBankingException(String message, Throwable cause) {
        super(message, cause);
    }
}
