/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api.impl;

import fixture.foreign.api.Task;

/** A concrete class in an excluded package: never reported; named by the API, so a declaration-only skeleton. */
public class TaskEntity implements Task {
    public String id;

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getCamundaFormKey() {
        return null;
    }
}
