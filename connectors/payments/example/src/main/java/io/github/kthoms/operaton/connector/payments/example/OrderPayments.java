/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/** Starts the order payment and the order refund processes. */
@Service
public class OrderPayments {

    private final RuntimeService runtimeService;

    public OrderPayments(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Places an order: creates the payment at the provider and waits for the customer to pay.
     *
     * @param orderId the business key and the merchant reference of the payment, letters and digits, for example {@code O1001}
     * @param amount the amount in decimal notation, for example {@code 49.90}
     * @param currency the ISO 4217 code, for example {@code EUR}
     * @return the started process instance, waiting for the payment notification
     */
    public ProcessInstance place(String orderId, String amount, String currency) {
        return runtimeService.startProcessInstanceByKey(
                "order-payment", orderId, Map.of("orderId", orderId, "amount", amount, "currency", currency));
    }

    /**
     * Refunds a paid order, fully or partly.
     *
     * @param orderId the business key of the refund process
     * @param paymentId the provider's id of the payment ({@code paymentId} of the paid order)
     * @param amount the amount to give back
     * @param currency the ISO 4217 code of the payment
     * @return the started process instance
     */
    public ProcessInstance refund(String orderId, String paymentId, String amount, String currency) {
        return runtimeService.startProcessInstanceByKey(
                "order-refund",
                orderId,
                Map.of(
                        "paymentId", paymentId,
                        "refundReference", "refund-" + orderId,
                        "amount", amount,
                        "currency", currency));
    }
}
