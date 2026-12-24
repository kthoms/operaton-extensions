/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

/** Has a member beyond its constructors: hand-written. */
public class BpmnError extends ProcessEngineException {
    private static final long serialVersionUID = 1L;
    private final String errorCode;

    public BpmnError(String errorCode) {
        super();
        this.errorCode = errorCode;
    }

    public BpmnError(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
