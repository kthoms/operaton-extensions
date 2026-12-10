/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/Step.java (Apache-2.0)
 * Changes: adapted to org.operaton, new: validate, the per-instance state lives in the context.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step;

/**
 * One unit of work of a migration plan. A step object is shared by all instances of a run and must not
 * keep per-instance state: keep it in the {@link StepExecutionContext} instead.
 */
public interface Step {

    /**
     * Checks the step once per run, before any instance is touched. The context has no process instance.
     * Throw to reject the plan.
     */
    default void validate(StepExecutionContext context) {}

    /**
     * Prepare this step before changes are applied.
     * E.g. save (partial) state of process instance before migration.
     */
    default void prepare(StepExecutionContext context) {}

    /**
     * Perform changes to the process instance.
     */
    void perform(StepExecutionContext context);
}
