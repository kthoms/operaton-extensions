/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** A stand-in for a CRM client: records what the process handed it. One instance per test. */
public class CrmClient implements JavaDelegate {

    final List<Map<String, Object>> delegateCalls = new CopyOnWriteArrayList<>();
    final List<String> sendCalls = new CopyOnWriteArrayList<>();

    @Override
    public void execute(DelegateExecution execution) {
        delegateCalls.add(Map.of(
                "apiToken", String.valueOf(execution.getVariable("apiToken")),
                "authorization", String.valueOf(execution.getVariable("authorization")),
                "headers", String.valueOf(execution.getVariable("headers")),
                "apiTokenTransient", execution.getVariableTyped("apiToken").isTransient()));
    }

    /**
     * The method the expression of the "Notify CRM" task calls.
     *
     * @param token the API token
     * @param customerId the customer
     * @return a status that is stored as a variable
     */
    public String send(String token, String customerId) {
        sendCalls.add(token + "|" + customerId);
        return "sent";
    }
}
