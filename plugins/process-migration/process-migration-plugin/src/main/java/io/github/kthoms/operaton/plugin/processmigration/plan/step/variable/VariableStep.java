/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/VariableStep.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced by a builder, the value read in prepare lives in the step context (the step is shared by all instances), report lines, new shortcut factories, a null conversion result fails. optional required() flag.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable;

import io.github.kthoms.operaton.plugin.processmigration.ProcessMigrationException;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.Step;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.model.ModelStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.ReadConstantValue;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.ReadProcessVariable;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.ReadStrategy;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.WriteProcessVariable;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.WriteStrategy;
import java.util.Objects;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Advanced operations on variables.
 * <p>
 * Variables are already copied by the {@link ModelStep}, but advanced
 * operations like renaming, changing type or value are not supported.
 * <p>
 * This step reads a variable from the old instance in its {@link #prepare(StepExecutionContext)} method.
 * Then applies a transformation and writes the result in its {@link #perform(StepExecutionContext)} method.
 * <p>
 * Source and target variable are determined by a {@link ReadStrategy} and a {@link WriteStrategy}.
 * The transformation is performed by a {@link Conversion}.
 * <p>
 * A source variable that does not exist is skipped, and the report says so.
 */
public final class VariableStep implements Step {

    private final ReadStrategy readStrategy;
    private final WriteStrategy writeStrategy;
    private final String sourceVariableName;
    private final String targetVariableName;
    private final Conversion conversion;
    private final boolean required;

    private VariableStep(
            ReadStrategy readStrategy,
            WriteStrategy writeStrategy,
            String sourceVariableName,
            String targetVariableName,
            Conversion conversion,
            boolean required) {
        this.readStrategy = Objects.requireNonNull(readStrategy, "readStrategy");
        this.writeStrategy = Objects.requireNonNull(writeStrategy, "writeStrategy");
        this.sourceVariableName = Objects.requireNonNull(sourceVariableName, "sourceVariableName");
        this.targetVariableName = targetVariableName;
        this.conversion = conversion;
        this.required = required;
    }

    /** Renames a process variable. */
    public static VariableStep rename(String from, String to) {
        return builder().sourceVariableName(from).targetVariableName(to).build();
    }

    /** Converts the type or value of a process variable in place. */
    public static VariableStep convert(String name, Conversion conversion) {
        return builder().sourceVariableName(name).conversion(conversion).build();
    }

    /** Renames a process variable and converts its type or value. */
    public static VariableStep renameAndConvert(String from, String to, Conversion conversion) {
        return builder()
                .sourceVariableName(from)
                .targetVariableName(to)
                .conversion(conversion)
                .build();
    }

    /** Creates a process variable with a constant value, replacing a variable of that name. */
    public static VariableStep constant(String name, TypedValue value) {
        return builder()
                .readStrategy(new ReadConstantValue(value))
                .sourceVariableName(name)
                .build();
    }

    /** A builder; the strategies default to process variables. */
    public static Builder builder() {
        return new Builder();
    }

    public String getSourceVariableName() {
        return sourceVariableName;
    }

    public String getTargetVariableName() {
        return targetVariableName;
    }

    @Override
    public void prepare(StepExecutionContext context) {
        context.remember(
                this, new Read(readStrategy.read(context, sourceVariableName).orElse(null)));
    }

    @Override
    public void perform(StepExecutionContext context) {
        Read read = (Read) context.recall(this)
                .orElseThrow(() -> new IllegalStateException("perform() ran without prepare() for " + this));
        if (read.value == null) {
            if (required) {
                throw new ProcessMigrationException(
                        "variable '" + sourceVariableName + "' is required by " + this + " but does not exist");
            }
            context.record("variable '" + sourceVariableName + "' not present, skipped");
            return;
        }
        TypedValue converted = converter().apply(read.value);
        if (converted == null) {
            throw new ProcessMigrationException("the conversion of variable '" + sourceVariableName
                    + "' returned null; return a TypedValue," + " use Variables.untypedNullValue() for a null value");
        }
        writeStrategy.write(context, targetVariableName(), converted);
        context.record("variable '" + sourceVariableName + "' (" + type(read.value) + ") -> '" + targetVariableName()
                + "' (" + type(converted) + ")");
        if (isRename()) {
            readStrategy.remove(context, sourceVariableName);
        }
    }

    @Override
    public String toString() {
        return "VariableStep[" + sourceVariableName + (isRename() ? " -> " + targetVariableName : "") + "]";
    }

    private static String type(TypedValue value) {
        return value.getType() == null ? "untyped" : value.getType().getName();
    }

    private Conversion converter() {
        return conversion != null ? conversion : Conversion.ID;
    }

    private String targetVariableName() {
        return isRename() ? targetVariableName : sourceVariableName;
    }

    private boolean isRename() {
        return targetVariableName != null && !targetVariableName.equals(sourceVariableName);
    }

    private record Read(TypedValue value) {}

    /** Builder for {@link VariableStep}. */
    public static final class Builder {
        private ReadStrategy readStrategy = new ReadProcessVariable();
        private WriteStrategy writeStrategy = new WriteProcessVariable();
        private String sourceVariableName;
        private String targetVariableName;
        private Conversion conversion;
        private boolean required;

        private Builder() {}

        /**
         * Fail the instance when the source variable does not exist, instead of skipping the step and
         * saying so in the report (the default).
         */
        public Builder required() {
            this.required = true;
            return this;
        }

        public Builder readStrategy(ReadStrategy readStrategy) {
            this.readStrategy = readStrategy;
            return this;
        }

        public Builder writeStrategy(WriteStrategy writeStrategy) {
            this.writeStrategy = writeStrategy;
            return this;
        }

        public Builder sourceVariableName(String sourceVariableName) {
            this.sourceVariableName = sourceVariableName;
            return this;
        }

        /** The new name; leave unset to keep the name. */
        public Builder targetVariableName(String targetVariableName) {
            this.targetVariableName = targetVariableName;
            return this;
        }

        public Builder conversion(Conversion conversion) {
            this.conversion = conversion;
            return this;
        }

        public VariableStep build() {
            return new VariableStep(
                    readStrategy, writeStrategy, sourceVariableName, targetVariableName, conversion, required);
        }
    }
}
