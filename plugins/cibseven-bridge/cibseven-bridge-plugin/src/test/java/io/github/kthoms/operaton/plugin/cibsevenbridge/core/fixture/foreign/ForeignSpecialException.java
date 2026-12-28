/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign;

/** Fixture: an unmapped subclass of a mapped foreign engine exception. */
public class ForeignSpecialException extends ForeignEngineException {
    public ForeignSpecialException(String message) {
        super(message, null);
    }
}
