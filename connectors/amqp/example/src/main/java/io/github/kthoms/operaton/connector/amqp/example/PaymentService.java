/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.example;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * The booking step of the payment process (stands in for a call to a payment provider) and the builder of the event
 * payloads published at the end. Stateless, thread-safe.
 */
@Component("paymentService")
public class PaymentService implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("transactionId", UUID.randomUUID().toString());
    }

    /** The payload of the event published at the end of the process; the connector writes the map as JSON. */
    public Map<String, Object> event(DelegateExecution execution, String status) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("paymentId", execution.getVariable("paymentId"));
        event.put("status", status);
        event.put("amount", execution.getVariable("amount"));
        if (execution.getVariable("transactionId") != null) {
            event.put("transactionId", execution.getVariable("transactionId"));
        }
        return event;
    }
}
