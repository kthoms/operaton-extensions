/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.registrations;

/** Fixture: registerAll fails. */
public final class ThrowingRegistrations {
    private ThrowingRegistrations() {}

    public static void registerAll() {
        throw new IllegalArgumentException("registration boom");
    }
}
