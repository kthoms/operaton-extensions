/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

public interface DelegateExecution {
    String getId();

    void setVariable(String name, Object value);

    Object getVariable(String name);

    /** Dynamic and rebuilt by the runtime: converted. */
    java.util.Collection<Object> getVariableValues();

    /** Dynamic in a container the runtime does not rebuild: not converted. */
    java.util.Optional<Object> findVariable(String name);

    Object[] getVariableArray();

    java.util.Map<Object, String> getVariableNames();
}
