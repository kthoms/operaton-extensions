/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

public interface Task {
    String getId();

    String getOperatonFormKey();

    default String describe() {
        return "operaton task " + getId();
    }

    /** A default method with a counterpart whose type cannot cross (a class object). */
    default Class<?> kind() {
        return getClass();
    }
}
