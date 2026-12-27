/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

/** Set by {@link StaticInitDelegate}'s static initializer: reading it does not initialize the delegate. */
final class StaticInitProbe {

    static volatile boolean delegateInitialized;

    private StaticInitProbe() {}
}
