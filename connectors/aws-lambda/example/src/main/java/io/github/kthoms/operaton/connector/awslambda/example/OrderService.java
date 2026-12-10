/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Starts the order process; call it from a REST controller, a message listener or a test. */
@Service
public class OrderService {

    private final RuntimeService runtimeService;

    public OrderService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** Starts "Order credit check" and returns the process instance id. */
    public String submit(String orderId, String customer, long amount) {
        return runtimeService
                .startProcessInstanceByKey(
                        "order-credit-check",
                        orderId,
                        Map.of("orderId", orderId, "customer", customer, "amount", amount))
                .getId();
    }
}
