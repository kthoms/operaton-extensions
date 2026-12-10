/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/model/ModelStep.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced, the engine plan is built and validated once per run, static factories, fails loudly on an invalid plan. passes the plan's skipCustomListeners/skipIoMappings to the engine migration.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.model;

import io.github.kthoms.operaton.plugin.processmigration.ProcessMigrationException;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.Step;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;
import org.operaton.bpm.engine.migration.MigrationPlan;
import org.operaton.bpm.engine.migration.MigrationPlanBuilder;
import org.operaton.bpm.engine.migration.MigrationPlanExecutionBuilder;

/** Moves the instance to the target definition with the engine's built-in process instance migration. */
public final class ModelStep implements Step {

    private final MigrationPlanFactory migrationPlanFactory;

    public ModelStep(MigrationPlanFactory migrationPlanFactory) {
        this.migrationPlanFactory = Objects.requireNonNull(migrationPlanFactory, "migrationPlanFactory");
    }

    /** Maps every activity of the source to the activity with the same id in the target. */
    public static ModelStep mapEqualActivities() {
        return using(builder -> builder);
    }

    /**
     * Maps equal activities, then lets {@code customizer} add or replace instructions, e.g.
     * {@code b -> b.mapActivities("oldTask", "newTask")}.
     */
    public static ModelStep using(UnaryOperator<MigrationPlanBuilder> customizer) {
        Objects.requireNonNull(customizer, "customizer");
        return new ModelStep((runtimeService, source, target) -> customizer
                .apply(runtimeService.createMigrationPlan(source, target).mapEqualActivities())
                .build());
    }

    @Override
    public void validate(StepExecutionContext context) {
        plan(context);
    }

    @Override
    public void perform(StepExecutionContext context) {
        MigrationPlanExecutionBuilder execution = context.getProcessEngine()
                .getRuntimeService()
                .newMigration(plan(context))
                .processInstanceIds(List.of(context.getProcessInstanceId()));
        if (context.isSkipCustomListeners()) {
            execution.skipCustomListeners();
        }
        if (context.isSkipIoMappings()) {
            execution.skipIoMappings();
        }
        execution.execute();
        context.record("migrated to " + context.getTargetProcessDefinitionId());
    }

    private MigrationPlan plan(StepExecutionContext context) {
        return (MigrationPlan) context.getRunCache().computeIfAbsent(this, key -> {
            try {
                return migrationPlanFactory.create(
                        context.getProcessEngine().getRuntimeService(),
                        context.getSourceProcessDefinitionId(),
                        context.getTargetProcessDefinitionId());
            } catch (RuntimeException e) {
                throw new ProcessMigrationException("the engine rejected the migration plan: " + e.getMessage(), e);
            }
        });
    }
}
