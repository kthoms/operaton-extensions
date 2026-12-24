/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api.impl;

/** A generic superclass whose type parameter is bounded. */
public abstract class CoreContext<T extends CoreExec> {
    protected final T execution;

    protected CoreContext(T execution) {
        this.execution = execution;
    }

    public T getExecution() {
        return execution;
    }
}
