/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.exception.OperatonNotAllowed;

/** Fixture: unregistered subclass in a parent package of its registered superclass's package. */
public class OperatonSuspended extends OperatonNotAllowed {
    public OperatonSuspended(String message) {
        super(message, null);
    }
}
