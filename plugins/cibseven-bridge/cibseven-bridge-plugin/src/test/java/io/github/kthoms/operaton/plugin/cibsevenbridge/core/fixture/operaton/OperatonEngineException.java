/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton;

/** Fixture: an Operaton engine exception. */
public class OperatonEngineException extends RuntimeException {
    public OperatonEngineException(String message, Throwable cause) {
        super(message, cause);
    }
}
