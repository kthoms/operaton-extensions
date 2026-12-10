/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Receives sales orders and starts their release. */
@Service
public class OrderService {

    public static final String PROCESS_KEY = "order-release";

    private final RuntimeService runtimeService;

    public OrderService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the order process.
     *
     * @param customerName the name of the customer as typed in the web shop; any text, it is bound into
     *     the OData filter as a string literal and cannot change the query
     * @param product the product number
     * @param quantity the ordered quantity
     * @return the process instance id
     */
    public String receive(String customerName, String product, int quantity) {
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY, Map.of("customerName", customerName, "product", product, "quantity", quantity))
                .getId();
    }
}
