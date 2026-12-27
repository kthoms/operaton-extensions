/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api.impl.delegate;

import fixture.foreign.api.DelegateExecution;

/** A callback inside an excluded package. */
public interface JavaDelegate {
    void execute(DelegateExecution execution) throws Exception;
}
