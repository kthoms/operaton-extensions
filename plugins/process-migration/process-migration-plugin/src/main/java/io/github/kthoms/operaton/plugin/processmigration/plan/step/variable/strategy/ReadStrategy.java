/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/ReadStrategy.java (Apache-2.0)
 * Changes: adapted to org.operaton, the absent value is an Optional.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableStep;
import java.util.Optional;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * A ReadStrategy defines how a {@link VariableStep} reads values and
 * removes variables (used with renaming only).
 */
public interface ReadStrategy extends DeleteStrategy {

    /**
     * Returns the {@link TypedValue} of the variable {@code variableName}.
     *
     * @param stepExecutionContext the context of this strategy's execution
     * @param variableName         the variable to read
     * @return the {@link TypedValue} or {@link Optional#empty()} when the variable does not exist
     */
    Optional<TypedValue> read(StepExecutionContext stepExecutionContext, String variableName);
}
