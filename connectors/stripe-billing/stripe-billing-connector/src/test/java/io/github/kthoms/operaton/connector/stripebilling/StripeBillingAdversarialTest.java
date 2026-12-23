/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Adversarial inputs of the update and cancel-at-period-end actions, against a WireMock server. */
class StripeBillingAdversarialTest {

    private static WireMockServer server;
    private static StripeAccountRegistry registry;
    private static final CallContext CONTEXT = new CallContext("pi-1", "job-1", "task");

    @BeforeAll
    static void start() {
        server = TestSupport.startServer();
        server.start();
        server.stubFor(post(urlEqualTo("/v1/subscriptions/sub_1"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_1\"}")));
        registry =
                new StripeAccountRegistry(Map.of("wm", TestAccounts.config("http://127.0.0.1:" + server.port())), null);
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    private static Map<String, Object> params(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void cancelAtPeriodEndCannotBeUndoneThroughTheParametersMap() {
        assertThatThrownBy(() -> StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END.execute(
                        registry,
                        params("subscriptionId", "sub_1", "parameters", Map.of("cancel_at_period_end", "false")),
                        true,
                        Set.of(),
                        CONTEXT))
                .hasMessageContaining("overlaps");
    }

    @Test
    void aSubscriptionIdWithAPathTraversalIsRefused() {
        assertThatThrownBy(() -> StripeAction.SUBSCRIPTION_RETRIEVE.execute(
                        registry, params("subscriptionId", "../customers/cus_1"), true, Set.of(), CONTEXT))
                .hasMessageContaining("not a Stripe object id");
    }
}
