/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The built-in start and end listener of one guarded process definition. A built-in listener is not skipped by
 * {@code skipCustomListeners}, and the start listener is the first of the process, so a refused start has run no
 * listener of the model.
 *
 * <p>Start: claims the key of the new instance ({@link Guard#claim}). End (also cancellation, a modification that
 * cancels every activity, a cascading deletion): releases the instance's row. Immutable and thread-safe.
 */
final class StartGuardListener implements ExecutionListener {

    private static final Logger LOG = LoggerFactory.getLogger(StartGuardListener.class);

    private final String processDefinitionKey;
    private final StartRule rule;
    private final Guard guard;

    StartGuardListener(String processDefinitionKey, StartRule rule, Guard guard) {
        this.processDefinitionKey = processDefinitionKey;
        this.rule = rule;
        this.guard = guard;
    }

    @Override
    public void notify(DelegateExecution execution) {
        if (EVENTNAME_START.equals(execution.getEventName())) {
            started(execution);
        } else if (EVENTNAME_END.equals(execution.getEventName())) {
            guard.release(EngineAccess.commandContext(), execution.getProcessInstanceId());
        } else {
            throw new IllegalStateException("The idempotent start listener of '" + processDefinitionKey
                    + "' was called for the event '" + execution.getEventName() + "'; it handles start and end only");
        }
    }

    private void started(DelegateExecution execution) {
        CommandContext commandContext = EngineAccess.commandContext();
        HistoryRequirement.checkTracking(
                commandContext.getProcessEngineConfiguration(), guard.allowUntrackedKeyChanges());
        String businessKey = execution.getProcessBusinessKey();
        if (businessKey == null || businessKey.isEmpty()) {
            LOG.debug(
                    "Process instance {} of '{}' has no business key: not guarded",
                    execution.getProcessInstanceId(),
                    processDefinitionKey);
            return;
        }
        guard.claim(
                commandContext,
                new GuardKey(processDefinitionKey, businessKey, execution.getTenantId()),
                execution.getProcessInstanceId(),
                rule,
                // a call activity's instance is not the start of the running command
                execution.getSuperExecution() == null);
    }
}
