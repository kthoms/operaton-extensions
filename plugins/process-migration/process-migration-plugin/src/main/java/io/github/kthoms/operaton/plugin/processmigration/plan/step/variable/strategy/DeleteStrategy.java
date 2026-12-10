/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/DeleteStrategy.java (Apache-2.0)
 * Changes: adapted to org.operaton.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableDeleteStep;

/**
 * A DeleteStrategy defines how a {@link VariableDeleteStep} removes
 * variables.
 */
public interface DeleteStrategy {

    /**
     * Removes a variable. This is used in the context of renaming variables.
     * <p>
     * This method is placed in the <strong>read</strong> interface because it's the source variable that is to be deleted.
     * {@link WriteStrategy}s might not know about the source variable and are therefore unable to delete it.
     *
     * @param stepExecutionContext the context of this strategy's execution
     * @param variableName         the variable to delete
     */
    void remove(StepExecutionContext stepExecutionContext, String variableName);
}
