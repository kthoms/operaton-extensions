/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

public class ProcessEngineException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ProcessEngineException() {
        super();
    }

    public ProcessEngineException(String message) {
        super(message);
    }

    public ProcessEngineException(String message, Throwable cause) {
        super(message, cause);
    }

    public ProcessEngineException(Throwable cause) {
        super(cause);
    }
}
