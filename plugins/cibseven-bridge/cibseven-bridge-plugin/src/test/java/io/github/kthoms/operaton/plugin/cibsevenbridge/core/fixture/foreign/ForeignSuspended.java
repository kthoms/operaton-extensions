/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.exception.ForeignNotAllowed;

/** Fixture: unregistered foreign subclass in a parent package of its registered superclass's package. */
public class ForeignSuspended extends ForeignNotAllowed {
    public ForeignSuspended(String message) {
        super(message, null);
    }
}
