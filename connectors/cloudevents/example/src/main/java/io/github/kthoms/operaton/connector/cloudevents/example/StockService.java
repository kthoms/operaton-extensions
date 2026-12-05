/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.example;

import java.util.UUID;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Reserves stock for an order; more than {@value #STOCK_ON_HAND} items is a modelled business error. */
@Component("stockService")
public class StockService implements JavaDelegate {

    static final long STOCK_ON_HAND = 100;

    @Override
    public void execute(DelegateExecution execution) {
        Object quantity = execution.getVariable("quantity");
        if (!(quantity instanceof Number number)) {
            throw new IllegalStateException(
                    "order %s has no numeric quantity: %s".formatted(execution.getProcessBusinessKey(), quantity));
        }
        if (number.longValue() > STOCK_ON_HAND) {
            throw new BpmnError("OUT_OF_STOCK", "only %d items on hand".formatted(STOCK_ON_HAND));
        }
        execution.setVariable(
                "reservationId", "res-" + UUID.randomUUID().toString().substring(0, 8));
    }
}
