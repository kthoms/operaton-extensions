/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

public abstract class ProcessEngineConfiguration {
    public abstract TaskService getTaskService();

    protected interface Hook {
        void run();
    }
}
