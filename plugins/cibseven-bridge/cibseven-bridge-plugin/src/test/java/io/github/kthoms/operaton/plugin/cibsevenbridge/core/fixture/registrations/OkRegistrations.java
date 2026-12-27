/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.registrations;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.util.concurrent.atomic.AtomicInteger;

/** Fixture: a generated-style Registrations whose registerAll converts re-entrantly. */
public final class OkRegistrations {
    public static final AtomicInteger CALLS = new AtomicInteger();

    public interface RegForeign {}

    public static final class RegOperaton {}

    private OkRegistrations() {}

    public static void registerAll() {
        CALLS.incrementAndGet();
        Bridge.register(RegForeign.class, RegOperaton.class, o -> o, f -> f);
        // a conversion on the loading thread must not run registerAll again
        Bridge.toOperaton("already operaton", String.class);
    }
}
