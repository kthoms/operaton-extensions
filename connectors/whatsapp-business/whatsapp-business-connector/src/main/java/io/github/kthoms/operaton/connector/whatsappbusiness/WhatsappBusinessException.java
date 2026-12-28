/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

/**
 * A failure of the WhatsApp Business connector: invalid configuration or parameters, a call that cannot be made
 * (transport, timeout) or an answer that cannot be read. Messages never contain the access token, the app secret or the
 * webhook verify token.
 */
public class WhatsappBusinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public WhatsappBusinessException(String message) {
        super(message);
    }

    public WhatsappBusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
