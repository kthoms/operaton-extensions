/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/VariableDeleteStep.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced by a builder, shortcut factories, report line.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.Step;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.DeleteStrategy;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.ReadProcessVariable;
import java.util.Objects;

/**
 * Deletes a variable.
 */
public final class VariableDeleteStep implements Step {

    private final DeleteStrategy deleteStrategy;
    private final String variableName;

    private VariableDeleteStep(DeleteStrategy deleteStrategy, String variableName) {
        this.deleteStrategy = Objects.requireNonNull(deleteStrategy, "deleteStrategy");
        this.variableName = Objects.requireNonNull(variableName, "variableName");
    }

    /** Deletes a process variable. */
    public static VariableDeleteStep delete(String variableName) {
        return builder()
                .deleteStrategy(new ReadProcessVariable())
                .variableName(variableName)
                .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public String getVariableName() {
        return variableName;
    }

    @Override
    public void perform(StepExecutionContext context) {
        deleteStrategy.remove(context, variableName);
        context.record("variable '" + variableName + "' deleted");
    }

    /** Builder for {@link VariableDeleteStep}. */
    public static final class Builder {
        private DeleteStrategy deleteStrategy;
        private String variableName;

        private Builder() {}

        public Builder deleteStrategy(DeleteStrategy deleteStrategy) {
            this.deleteStrategy = deleteStrategy;
            return this;
        }

        public Builder variableName(String variableName) {
            this.variableName = variableName;
            return this;
        }

        public VariableDeleteStep build() {
            return new VariableDeleteStep(deleteStrategy, variableName);
        }
    }
}
