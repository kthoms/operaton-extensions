/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.typedvariables;

import io.github.kthoms.operaton.plugin.typedvariables.internal.ObjectCodecs;

/** Exposes the internal Spin detection to the tests of this package. */
final class ObjectVariablesTestSupport {

    private ObjectVariablesTestSupport() {}

    static boolean spinPresent() {
        return ObjectCodecs.jsonAvailable();
    }
}
