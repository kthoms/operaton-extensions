/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

public interface DelegateExecution {
    String getId();

    void setVariable(String name, Object value);

    Object getVariable(String name);
}
