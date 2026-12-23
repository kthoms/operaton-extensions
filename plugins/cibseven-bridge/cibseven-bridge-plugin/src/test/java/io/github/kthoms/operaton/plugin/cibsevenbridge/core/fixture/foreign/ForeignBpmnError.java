/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign;

/** Fixture: stands in for the foreign BpmnError, which carries an error code. */
public class ForeignBpmnError extends RuntimeException {
    private final String errorCode;

    public ForeignBpmnError(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ForeignBpmnError(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
