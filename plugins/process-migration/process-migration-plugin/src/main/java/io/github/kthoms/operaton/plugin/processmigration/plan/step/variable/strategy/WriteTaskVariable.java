/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/WriteTaskVariable.java (Apache-2.0)
 * Changes: adapted to org.operaton; fails when the task does not exist instead of silently dropping the value.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.ProcessMigrationException;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.Objects;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link WriteStrategy} that writes a task variable. The task is identified by its TaskDefinitionKey.
 */
public class WriteTaskVariable extends AbstractReadWriteStrategy implements WriteStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(WriteTaskVariable.class);

    private final String taskDefinitionKey;

    public WriteTaskVariable(String taskDefinitionKey) {
        this.taskDefinitionKey = Objects.requireNonNull(taskDefinitionKey, "taskDefinitionKey");
    }

    @Override
    public void write(StepExecutionContext stepExecutionContext, String variableName, TypedValue value) {
        String taskId = getTaskId(stepExecutionContext, taskDefinitionKey)
                .orElseThrow(() -> new ProcessMigrationException("process instance "
                        + stepExecutionContext.getProcessInstanceId() + " has no open task '" + taskDefinitionKey
                        + "' to write the variable '" + variableName + "' to"));
        LOG.debug("writing task variable {} to {} (ID:{})", variableName, taskDefinitionKey, taskId);
        getTaskService(stepExecutionContext).setVariableLocal(taskId, variableName, value);
    }
}
