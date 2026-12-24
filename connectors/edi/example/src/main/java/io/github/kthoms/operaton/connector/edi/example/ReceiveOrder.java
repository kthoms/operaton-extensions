/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicLong;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.stereotype.Component;

/**
 * Prepares the intake: loads the ORDERS schema of the example (a file variable, because its text is longer than the
 * string variable limit) and picks the control number of the acknowledgement. A real system would draw the number
 * from a sequence kept per trading partner.
 */
@Component("receiveOrder")
public class ReceiveOrder implements JavaDelegate {

    static final String SCHEMA_RESOURCE = "/edi/orders-schema.xml";

    private final AtomicLong sequence = new AtomicLong();

    @Override
    public void execute(DelegateExecution execution) {
        if (execution.getVariableTyped("order", false) == null) {
            throw new IllegalStateException("The process variable 'order' (the received interchange) is required");
        }
        try (InputStream in = ReceiveOrder.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("The schema resource " + SCHEMA_RESOURCE + " is missing");
            }
            execution.setVariable(
                    "schema",
                    Variables.fileValue("orders-schema.xml")
                            .file(in.readAllBytes())
                            .create());
        } catch (IOException e) {
            throw new IllegalStateException("The schema resource " + SCHEMA_RESOURCE + " cannot be read", e);
        }
        execution.setVariable("acknowledgementNumber", "ACK-" + sequence.incrementAndGet());
    }
}
