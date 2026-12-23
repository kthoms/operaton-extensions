/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.exception;

/** Fixture: foreign counterpart of the registered not-allowed exception. */
public class ForeignNotAllowed extends RuntimeException {
    public ForeignNotAllowed(String message, Throwable cause) {
        super(message, cause);
    }
}
