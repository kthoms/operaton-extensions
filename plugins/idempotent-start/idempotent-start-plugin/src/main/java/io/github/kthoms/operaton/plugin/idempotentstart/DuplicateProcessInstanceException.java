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

import org.operaton.bpm.engine.ProcessEngineException;

/**
 * A start of a guarded process definition was refused because an instance with the same definition key,
 * business key and tenant already runs (or ended within the rule's finished window). The transaction of the
 * start is rolled back: nothing of the new instance is stored.
 *
 * <p>This is the type a REST layer maps to {@code 409 Conflict}. A call from outside any engine command
 * receives it unwrapped, whatever the engine wrapped around it; inside another command (a call activity, a
 * delegate) it is thrown into that command, which fails with it as the cause.
 */
public class DuplicateProcessInstanceException extends ProcessEngineException {

    private static final long serialVersionUID = 1L;

    private final String processDefinitionKey;
    private final String businessKey;
    private final String tenantId;
    private final String existingProcessInstanceId;
    private final boolean existingEnded;

    /** The command whose own (not a called or nested) start was refused; internal, never serialized. */
    private transient Object refusedBy;

    /**
     * @param existingProcessInstanceId the instance that holds the business key, or {@code null} when a concurrent
     *     start was detected by the database (the other transaction committed while this one waited for it, so
     *     its id is not readable in this one)
     */
    public DuplicateProcessInstanceException(
            String processDefinitionKey,
            String businessKey,
            String tenantId,
            String existingProcessInstanceId,
            boolean existingEnded) {
        this(
                message(processDefinitionKey, businessKey, tenantId, existingProcessInstanceId, existingEnded),
                processDefinitionKey,
                businessKey,
                tenantId,
                existingProcessInstanceId,
                existingEnded);
    }

    private DuplicateProcessInstanceException(
            String message,
            String processDefinitionKey,
            String businessKey,
            String tenantId,
            String existingProcessInstanceId,
            boolean existingEnded) {
        super(message);
        this.processDefinitionKey = processDefinitionKey;
        this.businessKey = businessKey;
        this.tenantId = tenantId;
        this.existingProcessInstanceId = existingProcessInstanceId;
        this.existingEnded = existingEnded;
    }

    /**
     * The same refusal without the id of the existing instance, for a caller who may not read that instance: its id
     * and whether it ended are not disclosed.
     */
    DuplicateProcessInstanceException withoutExistingInstance() {
        String scope = "process definition '" + processDefinitionKey + "' with business key '" + businessKey + "'"
                + (tenantId == null ? " (no tenant)" : " in tenant '" + tenantId + "'");
        DuplicateProcessInstanceException hidden = new DuplicateProcessInstanceException(
                "Duplicate start of " + scope + ": a process instance the caller may not read holds the key",
                processDefinitionKey,
                businessKey,
                tenantId,
                null,
                false);
        hidden.refusedBy = refusedBy;
        return hidden;
    }

    private static String message(
            String processDefinitionKey, String businessKey, String tenantId, String existingId, boolean ended) {
        String scope = "process definition '" + processDefinitionKey + "' with business key '" + businessKey + "'"
                + (tenantId == null ? " (no tenant)" : " in tenant '" + tenantId + "'");
        if (existingId == null) {
            return "Duplicate start of " + scope + ": a concurrent start with the same key committed first";
        }
        return "Duplicate start of " + scope + ": the process instance " + existingId
                + (ended ? " ended within the configured window" : " is still running");
    }

    /** The key of the guarded process definition. */
    public String getProcessDefinitionKey() {
        return processDefinitionKey;
    }

    /** The business key of the refused start. */
    public String getBusinessKey() {
        return businessKey;
    }

    /** The tenant of the refused start, or {@code null} for none. */
    public String getTenantId() {
        return tenantId;
    }

    /**
     * The instance that holds the business key, or {@code null} when a concurrent start won the race, or when the
     * caller of the start may not read the holder (authorizations or tenant check).
     */
    public String getExistingProcessInstanceId() {
        return existingProcessInstanceId;
    }

    /** True when the existing instance has ended (within the rule's finished window). */
    public boolean isExistingEnded() {
        return existingEnded;
    }

    Object refusedBy() {
        return refusedBy;
    }

    void refusedBy(Object command) {
        this.refusedBy = command;
    }
}
