/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.core;

/** Test stand-in for the bridge runtime core's {@code NotImplemented} (same API). */
public final class NotImplemented {
    private NotImplemented() {}

    public static UnsupportedOperationException of(Class<?> type, String method) {
        return new UnsupportedOperationException(
                "not implemented in the fixture bridge: " + type.getSimpleName() + "#" + method);
    }
}
