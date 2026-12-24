/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.util.List;
import java.util.Map;

/** Shared test fixtures: the WireMock server start and the smallest valid parameters of every action. */
final class TestSupport {

    private TestSupport() {}

    /** The smallest valid parameters of every action, for class tests over all of them. */
    static Map<StripeAction, Object[]> minimalParameters() {
        return Map.of(
                StripeAction.SUBSCRIPTION_CREATE,
                new Object[] {"customer", "cus_1", "items", List.of(Map.of("price", "price_1"))},
                StripeAction.SUBSCRIPTION_UPDATE,
                new Object[] {"subscriptionId", "sub_1", "cancelAtPeriodEnd", false},
                StripeAction.SUBSCRIPTION_CANCEL,
                new Object[] {"subscriptionId", "sub_1"},
                StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END,
                new Object[] {"subscriptionId", "sub_1"},
                StripeAction.SUBSCRIPTION_RETRIEVE,
                new Object[] {"subscriptionId", "sub_1"},
                StripeAction.PAYMENT_INTENT_CAPTURE,
                new Object[] {"paymentIntentId", "pi_1"},
                StripeAction.PAYMENT_INTENT_CANCEL,
                new Object[] {"paymentIntentId", "pi_1"},
                StripeAction.PAYOUT_CREATE,
                new Object[] {"amount", 100, "currency", "eur"},
                StripeAction.PAYOUT_RETRIEVE,
                new Object[] {"payoutId", "po_1"});
    }

    /**
     * A started WireMock server on a free port, bound to the IPv4 loopback address only. A server bound to the wildcard
     * address can be handed a port on which another process on the machine (a container's forwarded port, another
     * build's server) already listens on 127.0.0.1 or ::1: the OS allows both, a connection to localhost then reaches
     * the other listener and the test sees its 404. Bound to 127.0.0.1 itself, a taken port fails the start loudly, and
     * the next free port is tried.
     */
    static WireMockServer startServer() {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            WireMockServer server = new WireMockServer(
                    WireMockConfiguration.options().dynamicPort().bindAddress("127.0.0.1"));
            try {
                server.start();
                return server;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw new IllegalStateException("could not start a WireMock server on 127.0.0.1 in 5 attempts", last);
    }
}
