/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import java.util.Map;
import org.operaton.bpm.engine.ManagementService;

/**
 * The database answers a query through the engine's own connection path (data source, pool, transaction):
 * reads the engine's small property table. A blocked data source or an exhausted pool shows up as a
 * time-out of {@link BoundedRunner}.
 */
public final class DatabaseCheck implements Check {

    private final ManagementService managementService;

    public DatabaseCheck(ManagementService managementService) {
        this.managementService = managementService;
    }

    @Override
    public String name() {
        return "database";
    }

    @Override
    public Outcome evaluate() {
        Map<String, String> properties = managementService.getProperties();
        return Outcome.up("the engine's database answered a query (" + properties.size() + " engine properties)");
    }
}
