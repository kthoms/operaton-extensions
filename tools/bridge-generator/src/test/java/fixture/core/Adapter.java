/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.core;

/** Test stand-in for the bridge runtime core's {@code Adapter} (same API). */
public interface Adapter<T> {
    T unwrap();
}
