/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import java.util.concurrent.atomic.AtomicLong;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Prepares the X12 intake: checks that the order is there and picks the control number of the 997 (nine digits, as X12
 * requires). No schema is applied to the 850 in this example. A real system would draw the number from a sequence kept
 * per trading partner.
 */
@Component("receiveX12Order")
public class ReceiveX12Order implements JavaDelegate {

    private final AtomicLong sequence = new AtomicLong();

    @Override
    public void execute(DelegateExecution execution) {
        // not deserialized: the variable is a file value
        if (execution.getVariableTyped("order", false) == null) {
            throw new IllegalStateException("The process variable 'order' (the received interchange) is required");
        }
        execution.setVariable("acknowledgementNumber", "%09d".formatted(sequence.incrementAndGet()));
    }
}
