/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.exception;

/** Fixture: registered; lives in a subpackage, its subclass in the parent package (as NotAllowedException). */
public class OperatonNotAllowed extends RuntimeException {
    public OperatonNotAllowed(String message, Throwable cause) {
        super(message, cause);
    }
}
