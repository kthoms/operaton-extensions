/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/model/MigrationPlanFactory.java (Apache-2.0)
 * Changes: adapted to org.operaton; takes the RuntimeService instead of extending BiFunction, so a plan can be built without capturing the service.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.model;

import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.migration.MigrationPlan;

/** Builds the engine's migration plan between two process definitions. */
@FunctionalInterface
public interface MigrationPlanFactory {

    /**
     * Builds and validates the engine plan; the engine's build() throws when the plan is invalid.
     *
     * @param runtimeService the engine's runtime service
     * @param sourceProcessDefinitionId id of the source definition
     * @param targetProcessDefinitionId id of the target definition
     */
    MigrationPlan create(
            RuntimeService runtimeService, String sourceProcessDefinitionId, String targetProcessDefinitionId);
}
