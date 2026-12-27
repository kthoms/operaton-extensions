/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

/** Has an Operaton counterpart but is not listed as a callback: facade only, no reverse adapter. */
public interface TaskListener {
    void notify(Task task);
}
