/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/WriteProcessVariable.java (Apache-2.0)
 * Changes: adapted to org.operaton.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link WriteStrategy} that writes a process variable.
 */
public class WriteProcessVariable extends AbstractReadWriteStrategy implements WriteStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(WriteProcessVariable.class);

    @Override
    public void write(StepExecutionContext stepExecutionContext, String variableName, TypedValue value) {
        LOG.debug("writing process variable {}", variableName);
        getRuntimeService(stepExecutionContext)
                .setVariable(stepExecutionContext.getProcessInstanceId(), variableName, value);
    }
}
