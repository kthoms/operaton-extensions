/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton;

/** Fixture: an unmapped subclass of a mapped Operaton engine exception. */
public class OperatonSpecialException extends OperatonEngineException {
    public OperatonSpecialException(String message) {
        super(message, null);
    }
}
