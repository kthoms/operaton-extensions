/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

public interface Task {
    String getId();

    String getCamundaFormKey();

    default String describe() {
        return "foreign task " + getId();
    }

    /** A default method with a counterpart whose type cannot cross (a class object). */
    default Class<?> kind() {
        return getClass();
    }

    default String foreignOnly() {
        return "foreign only";
    }
}
