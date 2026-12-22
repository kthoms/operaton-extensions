/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs every breach as one structured {@code WARN} line of {@code key=value} pairs, starting with {@code sla.breach}.
 * The logger name is the name of this class, so an operator can route the line with the logging configuration.
 * Stateless, safe under the job executor.
 */
public final class LoggingSlaBreachListener implements SlaBreachListener {

    private static final Logger LOG = LoggerFactory.getLogger(LoggingSlaBreachListener.class);

    @Override
    public void onBreach(SlaBreach breach) {
        if (!LOG.isWarnEnabled()) {
            return;
        }
        LOG.warn(
                "sla.breach sla={} scope={} engine={} processDefinitionKey={} processInstanceId={} businessKey={}"
                        + " activityId={} taskId={} taskName={} assignee={} tenantId={} duration={} deadline={}"
                        + " detectedAt={} overdue={}",
                LogText.value(breach.slaName()),
                breach.scope(),
                LogText.value(breach.engineName()),
                LogText.value(breach.processDefinitionKey()),
                LogText.value(breach.processInstanceId()),
                LogText.value(breach.businessKey()),
                LogText.value(breach.activityId()),
                LogText.value(breach.taskId()),
                LogText.value(breach.taskName()),
                LogText.value(breach.taskAssignee()),
                LogText.value(breach.tenantId()),
                LogText.value(breach.duration()),
                breach.deadline(),
                breach.detectedAt(),
                breach.overdue());
    }
}
