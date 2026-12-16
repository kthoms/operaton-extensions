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

import java.sql.Connection;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the instance that holds a key after a start was refused, as the calling user sees it: the reads go
 * through the engine's query API inside this command, so the caller's authorizations and tenant memberships
 * apply.
 */
final class LookupExistingCmd implements Command<LookupExistingCmd.Result> {

    private static final Logger LOG = LoggerFactory.getLogger(LookupExistingCmd.class);

    /** The outcome of a lookup. */
    sealed interface Result {}

    /** The holder was found and is readable by the caller. */
    record Found(ExistingProcessInstance instance) implements Result {}

    /** A holder exists but the caller may not read it (authorization or tenant check). */
    record NotVisible(String processInstanceId) implements Result {}

    /** No holder any more: it ended (outside the window) between the refused start and this lookup. */
    record Gone() implements Result {}

    private final GuardKey key;
    private final StartRule rule;
    private final GuardRepository repository;

    LookupExistingCmd(GuardKey key, StartRule rule, GuardRepository repository) {
        this.key = key;
        this.rule = rule;
        this.repository = repository;
    }

    @Override
    public Result execute(CommandContext commandContext) {
        ProcessEngineConfigurationImpl configuration = commandContext.getProcessEngineConfiguration();
        Connection connection = EngineAccess.connection(commandContext);

        Optional<GuardRepository.Row> row = repository.find(connection, key);
        if (row.isPresent() && EngineAccess.holds(commandContext, row.get().processInstanceId(), key)) {
            String id = row.get().processInstanceId();
            RuntimeService runtime = configuration.getRuntimeService();
            ProcessInstance instance =
                    runtime.createProcessInstanceQuery().processInstanceId(id).singleResult();
            if (instance == null) {
                return new NotVisible(id);
            }
            try {
                return new Found(ExistingProcessInstance.running(instance, runtime.getVariablesLocalTyped(id, false)));
            } catch (AuthorizationException e) {
                // the caller may read the instance but not its variables (enforceSpecificVariablePermission):
                // answered with the duplicate exception, as for an instance the caller may not read
                LOG.debug("The caller may not read the variables of {}: {}", id, e.getMessage());
                return new NotVisible(id);
            }
        }
        if (rule.finishedWindow() != null) {
            HistoryRequirement.check(configuration, rule);
            Date since = new Date(
                    EngineAccess.now().getTime() - rule.finishedWindow().toMillis());
            Optional<String> ended = repository.findEndedSince(connection, key, since, null);
            if (ended.isPresent()) {
                return endedInstance(configuration.getHistoryService(), ended.get());
            }
        }
        return new Gone();
    }

    private static Result endedInstance(HistoryService history, String id) {
        HistoricProcessInstance instance = history.createHistoricProcessInstanceQuery()
                .processInstanceId(id)
                .singleResult();
        if (instance == null) {
            return new NotVisible(id);
        }
        List<HistoricVariableInstance> historic;
        try {
            historic = history.createHistoricVariableInstanceQuery()
                    .processInstanceId(id)
                    .disableCustomObjectDeserialization()
                    .list();
        } catch (AuthorizationException e) {
            LOG.debug("The caller may not read the historic variables of {}: {}", id, e.getMessage());
            return new NotVisible(id);
        }
        VariableMap variables = Variables.createVariables();
        for (HistoricVariableInstance variable : historic) {
            // the instance's own scope: a process instance's activity instance id is its own id
            if (id.equals(variable.getActivityInstanceId())) {
                variables.putValueTyped(variable.getName(), variable.getTypedValue());
            }
        }
        return new Found(ExistingProcessInstance.ended(instance, variables));
    }
}
