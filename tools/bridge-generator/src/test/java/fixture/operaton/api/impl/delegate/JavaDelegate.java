/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api.impl.delegate;

import fixture.operaton.api.DelegateExecution;

public interface JavaDelegate {
    void execute(DelegateExecution execution) throws Exception;
}
