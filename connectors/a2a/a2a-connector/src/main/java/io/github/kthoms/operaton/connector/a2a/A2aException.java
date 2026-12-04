/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

/**
 * An A2A call failed: bad configuration or input, a transport problem, an unexpected answer. It is a
 * plain runtime exception, so a failing service task raises an incident (and is retried like any
 * other failing job). Outcomes the agent reports on purpose (failed, rejected, input required) are
 * {@link A2aTaskOutcomeException}s instead.
 */
public class A2aException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public A2aException(String message) {
        super(message);
    }

    public A2aException(String message, Throwable cause) {
        super(message, cause);
    }
}
