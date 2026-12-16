/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.example;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.springframework.stereotype.Component;

/**
 * Reacts to a breached first response: the ticket task gets the highest priority and the process instance a variable
 * that the lead's task list can filter on. The starter hands every {@link SlaBreachListener} bean the breaches. The
 * listener runs in the transaction of the breach job and may be called again after a failure, so it only sets values.
 */
@Component
public class FirstResponseEscalation implements SlaBreachListener {

    /** Priority of an escalated ticket task. */
    public static final int ESCALATED_PRIORITY = 100;

    /** Process variable set when the first response is breached. */
    public static final String VARIABLE = "firstResponseBreached";

    private final TaskService taskService;
    private final RuntimeService runtimeService;

    public FirstResponseEscalation(TaskService taskService, RuntimeService runtimeService) {
        this.taskService = taskService;
        this.runtimeService = runtimeService;
    }

    @Override
    public void onBreach(SlaBreach breach) {
        if (breach.scope() == SlaScope.TASK && "first-response".equals(breach.slaName())) {
            taskService.setPriority(breach.taskId(), ESCALATED_PRIORITY);
            runtimeService.setVariable(breach.processInstanceId(), VARIABLE, true);
        }
    }
}
