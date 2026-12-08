/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.callback;

import io.github.kthoms.operaton.connector.sms.SmsException;

/** A callback was refused before correlation: bad signature, malformed body, unknown configuration. */
public class CallbackRejectedException extends SmsException {

    private final int status;
    private final String code;

    /**
     * @param status the HTTP status to answer with
     * @param code a short machine-readable reason ({@code invalid_signature}, {@code malformed})
     * @param message the reason for the log; never contains a secret or a full phone number
     */
    public CallbackRejectedException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
