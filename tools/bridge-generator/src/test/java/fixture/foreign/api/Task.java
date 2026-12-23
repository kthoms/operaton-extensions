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

    default String foreignOnly() {
        return "foreign only";
    }
}
