/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/** Starts the notification of a shipped order; the order id is the business key. */
@Service
public class OrderShipments {

    private final RuntimeService runtimeService;
    private final DeviceTokens deviceTokens;

    public OrderShipments(RuntimeService runtimeService, DeviceTokens deviceTokens) {
        this.runtimeService = runtimeService;
        this.deviceTokens = deviceTokens;
    }

    /**
     * Starts the order-shipped process for a customer's registered devices.
     *
     * @throws IllegalStateException when the customer has no registered device
     */
    public ProcessInstance shipped(String orderId, String customerId) {
        var tokens = deviceTokens.of(customerId);
        if (tokens.isEmpty()) {
            throw new IllegalStateException("Customer " + customerId + " has no registered device to notify");
        }
        return runtimeService.startProcessInstanceByKey(
                "order-shipped", orderId, Map.of("orderId", orderId, "customerId", customerId, "deviceTokens", tokens));
    }
}
