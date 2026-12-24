/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.registrations;

/** Fixture: the static initializer fails. */
public final class BadInitRegistrations {
    static {
        if (Boolean.parseBoolean("true")) {
            throw new IllegalStateException("static init boom");
        }
    }

    private BadInitRegistrations() {}

    public static void registerAll() {}
}
