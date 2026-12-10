/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/WriteStrategy.java (Apache-2.0)
 * Changes: adapted to org.operaton.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableStep;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * A WriteStrategy defines how a {@link VariableStep} writes variables.
 */
public interface WriteStrategy {

    /**
     * Writes a variable named {@code variableName} with value {@code value}.
     *
     * @param stepExecutionContext the context of this strategy's execution
     * @param variableName         the variable to write
     * @param value                TypedValue to write, must not be null, but the TypedValue's value may.
     */
    void write(StepExecutionContext stepExecutionContext, String variableName, TypedValue value);
}
