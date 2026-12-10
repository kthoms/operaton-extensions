/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/ReadTaskVariable.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced. reads without deserializing.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.Objects;
import java.util.Optional;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link ReadStrategy} that reads a task variable. The task is identified by its TaskDefinitionKey.
 */
public class ReadTaskVariable extends AbstractReadWriteStrategy implements ReadStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(ReadTaskVariable.class);

    private final String taskDefinitionKey;

    public ReadTaskVariable(String taskDefinitionKey) {
        this.taskDefinitionKey = Objects.requireNonNull(taskDefinitionKey, "taskDefinitionKey");
    }

    @Override
    public Optional<TypedValue> read(StepExecutionContext stepExecutionContext, String variableName) {
        return getTaskId(stepExecutionContext, taskDefinitionKey).map(id -> {
            LOG.debug("reading task variable {} from {} (ID:{})", variableName, taskDefinitionKey, id);
            return getTaskService(stepExecutionContext).getVariableLocalTyped(id, variableName, false);
        });
    }

    @Override
    public void remove(StepExecutionContext stepExecutionContext, String variableName) {
        getTaskId(stepExecutionContext, taskDefinitionKey).ifPresent(id -> {
            LOG.debug("removing task variable {} from {} (ID:{})", variableName, taskDefinitionKey, id);
            getTaskService(stepExecutionContext).removeVariable(id, variableName);
        });
    }
}
