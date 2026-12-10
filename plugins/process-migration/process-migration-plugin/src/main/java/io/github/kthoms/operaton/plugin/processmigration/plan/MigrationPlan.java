/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/MigrationPlan.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced by a builder, validation: exactly one ModelStep. skipCustomListeners/skipIoMappings options.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.Step;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.model.ModelStep;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * A plan to move the running instances of one process definition to another: the source, the target and
 * the steps that run for every instance. The steps are validated when the plan is built: exactly one
 * {@link ModelStep} moves the instance, any number of variable steps run before or after it.
 */
public final class MigrationPlan {

    private final ProcessDefinitionSpec from;
    private final ProcessDefinitionSpec to;
    private final List<Step> steps;
    private final boolean skipCustomListeners;
    private final boolean skipIoMappings;

    private MigrationPlan(
            ProcessDefinitionSpec from,
            ProcessDefinitionSpec to,
            List<Step> steps,
            boolean skipCustomListeners,
            boolean skipIoMappings) {
        this.from = from;
        this.to = to;
        this.steps = steps;
        this.skipCustomListeners = skipCustomListeners;
        this.skipIoMappings = skipIoMappings;
    }

    /**
     * Whether the engine migration skips the execution listeners of the activities it starts or ends, in
     * a dry run and in a real run alike.
     */
    public boolean isSkipCustomListeners() {
        return skipCustomListeners;
    }

    /** Whether the engine migration skips input/output mappings, in a dry run and in a real run alike. */
    public boolean isSkipIoMappings() {
        return skipIoMappings;
    }

    public ProcessDefinitionSpec getFrom() {
        return from;
    }

    public ProcessDefinitionSpec getTo() {
        return to;
    }

    /** The steps in the order they run. */
    public List<Step> getSteps() {
        return steps;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Builder for {@link MigrationPlan}. */
    public static final class Builder {
        private ProcessDefinitionSpec from;
        private ProcessDefinitionSpec to;
        private final List<Step> steps = new ArrayList<>();
        private boolean skipCustomListeners;
        private boolean skipIoMappings;

        private Builder() {}

        /**
         * The engine migration does not call execution listeners (the engine's {@code skipCustomListeners}).
         * Applies to the dry run and the real run, so a dry run then cannot fire them either.
         */
        public Builder skipCustomListeners() {
            this.skipCustomListeners = true;
            return this;
        }

        /**
         * The engine migration does not apply input/output mappings (the engine's {@code skipIoMappings}).
         * Applies to the dry run and the real run.
         */
        public Builder skipIoMappings() {
            this.skipIoMappings = true;
            return this;
        }

        public Builder from(ProcessDefinitionSpec from) {
            this.from = from;
            return this;
        }

        public Builder to(ProcessDefinitionSpec to) {
            this.to = to;
            return this;
        }

        public Builder step(Step step) {
            this.steps.add(Objects.requireNonNull(step, "step"));
            return this;
        }

        public Builder steps(Step... steps) {
            Arrays.stream(steps).forEach(this::step);
            return this;
        }

        public MigrationPlan build() {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            long modelSteps = steps.stream().filter(ModelStep.class::isInstance).count();
            if (modelSteps != 1) {
                throw new IllegalArgumentException(
                        "a migration plan needs exactly one ModelStep that moves the instance"
                                + " to the target definition, but has " + modelSteps);
            }
            return new MigrationPlan(from, to, List.copyOf(steps), skipCustomListeners, skipIoMappings);
        }
    }
}
