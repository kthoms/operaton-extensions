/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.core;

/** Test stand-in for the hand-written registrations the generated {@code Registrations} calls last. */
public final class HandwrittenRegistrations {
    public static int calls;

    private HandwrittenRegistrations() {}

    public static void registerAll() {
        calls++;
    }
}
