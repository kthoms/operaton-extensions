/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.example;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.springframework.stereotype.Component;

/**
 * The messages the claim process puts on the queues. The connector writes a map as a JSON text, so the process variables
 * need no serialization of their own. Stateless, thread-safe.
 */
@Component("claimService")
public class ClaimService {

    /** The work item for the assessment worker (an Azure Function in the scenario). */
    public Map<String, Object> assessmentRequest(DelegateExecution execution) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("claimId", execution.getVariable("claimId"));
        request.put("amount", new BigDecimal(required(execution, "amount").toString()));
        request.put("customer", execution.getVariable("customer"));
        return request;
    }

    /** The notice for the customer service system. */
    public Map<String, Object> notification(DelegateExecution execution, String outcome) {
        Map<String, Object> notification = new LinkedHashMap<>();
        notification.put("claimId", execution.getVariable("claimId"));
        notification.put("customer", execution.getVariable("customer"));
        notification.put("outcome", outcome);
        if (execution.getVariable("payout") != null) {
            notification.put("payout", execution.getVariable("payout"));
        }
        return notification;
    }

    private static Object required(DelegateExecution execution, String name) {
        Object value = execution.getVariable(name);
        if (value == null) {
            throw new IllegalStateException("The claim has no variable '" + name + "'");
        }
        return value;
    }
}
