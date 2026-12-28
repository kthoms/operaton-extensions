/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign;

/** Fixture: a foreign engine exception. */
public class ForeignEngineException extends RuntimeException {
    public ForeignEngineException(String message, Throwable cause) {
        super(message, cause);
    }
}
