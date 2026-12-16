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

import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceWithVariables;
import org.operaton.bpm.engine.variable.VariableMap;

/**
 * What a start in {@link DuplicateStartMode#RETURN_EXISTING} mode returns instead of a new instance: the instance
 * that already holds the business key, as it was read right after the refused start. A caller tells a new
 * instance from an existing one with {@code instanceof ExistingProcessInstance}.
 *
 * <p>{@link #getVariables()} are the variables of the instance's own scope, as a normal start returns them
 * (serialized object values are not deserialized): of a running instance its current variables, of an ended
 * instance (finished window) the ones in the engine's history. A snapshot: it does not follow the instance.
 */
public final class ExistingProcessInstance implements ProcessInstanceWithVariables {

    private final String id;
    private final String processDefinitionId;
    private final String processDefinitionKey;
    private final String businessKey;
    private final String rootProcessInstanceId;
    private final String caseInstanceId;
    private final String tenantId;
    private final boolean suspended;
    private final boolean ended;
    private final VariableMap variables;

    private ExistingProcessInstance(
            String id,
            String processDefinitionId,
            String processDefinitionKey,
            String businessKey,
            String rootProcessInstanceId,
            String caseInstanceId,
            String tenantId,
            boolean suspended,
            boolean ended,
            VariableMap variables) {
        this.id = id;
        this.processDefinitionId = processDefinitionId;
        this.processDefinitionKey = processDefinitionKey;
        this.businessKey = businessKey;
        this.rootProcessInstanceId = rootProcessInstanceId;
        this.caseInstanceId = caseInstanceId;
        this.tenantId = tenantId;
        this.suspended = suspended;
        this.ended = ended;
        this.variables = variables;
    }

    static ExistingProcessInstance running(ProcessInstance instance, VariableMap variables) {
        return new ExistingProcessInstance(
                instance.getId(),
                instance.getProcessDefinitionId(),
                instance.getProcessDefinitionKey(),
                instance.getBusinessKey(),
                instance.getRootProcessInstanceId(),
                instance.getCaseInstanceId(),
                instance.getTenantId(),
                instance.isSuspended(),
                false,
                variables);
    }

    static ExistingProcessInstance ended(HistoricProcessInstance instance, VariableMap variables) {
        return new ExistingProcessInstance(
                instance.getId(),
                instance.getProcessDefinitionId(),
                instance.getProcessDefinitionKey(),
                instance.getBusinessKey(),
                instance.getRootProcessInstanceId(),
                instance.getCaseInstanceId(),
                instance.getTenantId(),
                false,
                true,
                variables);
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getProcessInstanceId() {
        return id;
    }

    @Override
    public String getProcessDefinitionId() {
        return processDefinitionId;
    }

    @Override
    public String getProcessDefinitionKey() {
        return processDefinitionKey;
    }

    @Override
    public String getBusinessKey() {
        return businessKey;
    }

    @Override
    public String getRootProcessInstanceId() {
        return rootProcessInstanceId;
    }

    @Override
    public String getCaseInstanceId() {
        return caseInstanceId;
    }

    @Override
    public String getTenantId() {
        return tenantId;
    }

    @Override
    public boolean isSuspended() {
        return suspended;
    }

    /** True when the existing instance has ended (it was found within the rule's finished window). */
    @Override
    public boolean isEnded() {
        return ended;
    }

    @Override
    public VariableMap getVariables() {
        return variables;
    }

    @Override
    public String toString() {
        return "ExistingProcessInstance[id=" + id + ", processDefinitionId=" + processDefinitionId + ", businessKey="
                + businessKey + ", tenantId=" + tenantId + ", ended=" + ended + "]";
    }
}
