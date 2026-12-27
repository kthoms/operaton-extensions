/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Places an order: starts the order process, which sends the confirmation mail. */
@RestController
public class OrderController {

    static final String PROCESS_KEY = "order-process";

    private final RuntimeService runtimeService;

    public OrderController(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** {@code POST /orders/42?customerEmail=ada@example.org}: returns the id of the process instance. */
    @PostMapping("/orders/{orderId}")
    public String placeOrder(@PathVariable String orderId, @RequestParam String customerEmail) {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                PROCESS_KEY, orderId, Map.of("orderId", orderId, "customerEmail", customerEmail));
        return instance.getId();
    }
}
