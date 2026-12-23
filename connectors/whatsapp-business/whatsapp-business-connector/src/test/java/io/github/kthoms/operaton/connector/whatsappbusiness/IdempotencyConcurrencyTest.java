/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Round 3: two job executor threads running the same step at once, and a first send that fails. */
class IdempotencyConcurrencyTest extends AbstractWhatsappTest {

    private static final int THREADS = 8;

    @Test
    void concurrentExecutionsOfOneStepSendTheMessageOnce() throws Exception {
        startEngine(config());
        wiremock.stubFor(sendRequest().willReturn(accepted("wamid.C", Fixtures.PHONE).withFixedDelay(400)));
        WhatsappAccount account = plugin.getAccount();
        Map<String, Object> params = Map.of("to", Fixtures.PHONE, "text", "once", "idempotencyKey", "same");
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return WhatsappActions.execute(account, params, true, Set.of())
                            .get("messageId");
                }));
            }
            go.countDown();
            for (Future<Object> result : results) {
                assertThat(result.get()).isEqualTo("wamid.C");
            }
        } finally {
            pool.shutdownNow();
        }
        wiremock.verify(1, postRequestedFor(urlEqualTo(SEND_PATH)));
    }

    @Test
    void concurrentExecutionsAfterAFailedFirstSendStillSendOnceAfterTheFirstSuccess() throws Exception {
        startEngine(config());
        // the first request is refused, every later one accepted
        wiremock.stubFor(sendRequest()
                .inScenario("fail-once")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(graphError(400, 100, "Invalid parameter").withFixedDelay(300))
                .willSetStateTo("recovered"));
        wiremock.stubFor(sendRequest()
                .inScenario("fail-once")
                .whenScenarioStateIs("recovered")
                .willReturn(accepted("wamid.R", Fixtures.PHONE).withFixedDelay(300)));
        WhatsappAccount account = plugin.getAccount();
        Map<String, Object> params = Map.of("to", Fixtures.PHONE, "text", "retry", "idempotencyKey", "failed-first");
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        int succeeded = 0;
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        return WhatsappActions.execute(account, params, true, Set.of())
                                .get("messageId");
                    } catch (WhatsappApiException refused) {
                        return "refused";
                    }
                }));
            }
            go.countDown();
            for (Future<Object> result : results) {
                if ("wamid.R".equals(result.get())) {
                    succeeded++;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(succeeded).isPositive();
        // one refused request plus exactly one accepted one: the accepted message is never sent twice
        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
    }
}
