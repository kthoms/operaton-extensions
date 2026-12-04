/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.example;

import java.util.UUID;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * The step that needs the customer lock: reserving credit must not run twice at the same time for one customer.
 * Stands in for a read-modify-write on the customer's credit account.
 */
@Component("creditService")
public class CreditService implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("reservationId", UUID.randomUUID().toString());
    }
}
