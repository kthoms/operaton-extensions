/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/AbstractReadWriteStrategy.java (Apache-2.0)
 * Changes: adapted to org.operaton, abstract, the task lookup fails when the task definition key matches several tasks.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.ProcessMigrationException;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.List;
import java.util.Optional;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;

abstract class AbstractReadWriteStrategy {

    protected RuntimeService getRuntimeService(StepExecutionContext stepExecutionContext) {
        return stepExecutionContext.getProcessEngine().getRuntimeService();
    }

    protected TaskService getTaskService(StepExecutionContext stepExecutionContext) {
        return stepExecutionContext.getProcessEngine().getTaskService();
    }

    /** The id of the open task with the key in the instance; empty when there is none. */
    protected Optional<String> getTaskId(StepExecutionContext context, String taskDefinitionKey) {
        List<Task> tasks = context.getProcessEngine()
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(context.getProcessInstanceId())
                .taskDefinitionKey(taskDefinitionKey)
                .list();
        if (tasks.size() > 1) {
            throw new ProcessMigrationException("process instance " + context.getProcessInstanceId() + " has "
                    + tasks.size() + " open tasks with the definition key '" + taskDefinitionKey
                    + "' (multi-instance?): task variables cannot be addressed unambiguously");
        }
        return tasks.stream().findFirst().map(Task::getId);
    }
}
