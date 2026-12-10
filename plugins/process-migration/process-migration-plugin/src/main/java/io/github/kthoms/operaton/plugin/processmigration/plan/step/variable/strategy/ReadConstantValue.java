/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/ReadConstantValue.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.Objects;
import java.util.Optional;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** A {@link ReadStrategy} that yields a constant: use it to create a new variable. */
public class ReadConstantValue implements ReadStrategy {

    private final TypedValue value;

    public ReadConstantValue(TypedValue value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    @Override
    public Optional<TypedValue> read(StepExecutionContext stepExecutionContext, String variableName) {
        return Optional.of(value);
    }

    /** A constant has no source variable: there is nothing to remove. */
    @Override
    public void remove(StepExecutionContext stepExecutionContext, String variableName) {
        // intentionally empty: see the Javadoc
    }
}
