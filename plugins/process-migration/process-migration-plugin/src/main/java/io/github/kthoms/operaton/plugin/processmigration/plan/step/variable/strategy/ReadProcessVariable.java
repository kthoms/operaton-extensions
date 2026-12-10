/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/strategy/ReadProcessVariable.java (Apache-2.0)
 * Changes: adapted to org.operaton, absent variable detected by the engine's null result. reads without deserializing.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy;

import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.Optional;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link ReadStrategy} that reads a process variable.
 */
public class ReadProcessVariable extends AbstractReadWriteStrategy implements ReadStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(ReadProcessVariable.class);

    @Override
    public Optional<TypedValue> read(StepExecutionContext stepExecutionContext, String variableName) {
        LOG.debug("reading process variable {}", variableName);
        // not deserialized: an object variable whose class the migrating node does not have must still move
        return Optional.ofNullable(getRuntimeService(stepExecutionContext)
                .getVariableLocalTyped(stepExecutionContext.getProcessInstanceId(), variableName, false));
    }

    @Override
    public void remove(StepExecutionContext stepExecutionContext, String variableName) {
        LOG.debug("removing process variable {}", variableName);
        getRuntimeService(stepExecutionContext)
                .removeVariable(stepExecutionContext.getProcessInstanceId(), variableName);
    }
}
