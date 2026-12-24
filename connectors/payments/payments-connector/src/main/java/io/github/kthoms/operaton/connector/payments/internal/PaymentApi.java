/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import java.util.List;
import java.util.Map;

/**
 * The operations of a payment provider, one implementation per provider. Each returns its result parameters under the
 * names the README documents. Implementations are thread-safe: they cache access tokens in memory, guarded by a lock,
 * and hold nothing else that changes. Not API.
 */
public interface PaymentApi {

    /** The provider's name in results: {@code adyen}, {@code mollie} or {@code paypal}. */
    String name();

    /** Creates a payment and returns the link the customer opens. */
    Map<String, Object> create(Op op);

    /** Reads the state of a payment. */
    Map<String, Object> status(Op op);

    /** Captures an authorized payment. */
    Map<String, Object> capture(Op op);

    /** Cancels a payment that is not captured. */
    Map<String, Object> cancel(Op op);

    /** Refunds a captured payment. */
    Map<String, Object> refund(Op op);

    /**
     * Verifies the notification of a delivery and returns its events. Mollie fetches the payment and PayPal asks the
     * provider to verify the signature, so this may call the provider.
     *
     * @param op the context (no parameters) with the deadline of the verification
     * @param headers the request headers, names in lower case
     * @param body the raw request body
     * @return the events, never {@code null}; empty when the delivery holds nothing a process can use
     * @throws NotificationRejectedException when the delivery is not authentic or not readable
     */
    List<PaymentEvent> notification(Op op, Map<String, List<String>> headers, byte[] body);
}
