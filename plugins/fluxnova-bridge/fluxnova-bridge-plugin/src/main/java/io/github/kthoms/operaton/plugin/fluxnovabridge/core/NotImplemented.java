/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import java.util.Objects;

/** Builds the error for a foreign member the bridge cannot back. */
public final class NotImplemented {

    private NotImplemented() {}

    /**
     * Returns {@code UnsupportedOperationException("not implemented in the Fluxnova 7 bridge: <SimpleType>#<method>")}.
     *
     * @param type the foreign type declaring the member
     * @param method the member name
     */
    public static UnsupportedOperationException of(Class<?> type, String method) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(method, "method");
        return new UnsupportedOperationException(
                "not implemented in the Fluxnova 7 bridge: " + type.getSimpleName() + "#" + method);
    }
}
