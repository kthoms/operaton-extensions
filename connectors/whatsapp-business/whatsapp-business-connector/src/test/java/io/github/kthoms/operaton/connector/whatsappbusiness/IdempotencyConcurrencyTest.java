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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Round 3: two job executor threads running the same step at once, and a first send that fails. */
class IdempotencyConcurrencyTest extends AbstractWhatsappTest {

    private static final int THREADS = 8;

    @Test
    void concurrentExecutionsOfOneStepSendTheMessageOnce() throws Exception {
        startEngine(config());
        wiremock.stubFor(
                sendRequest().willReturn(accepted("wamid.C", Fixtures.PHONE).withFixedDelay(400)));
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

    @Test
    void afterAFailedFirstSendTwoWaitersAndALateCallerSendTheAcceptedMessageOnce() throws Exception {
        startEngine(config());
        // request 1 is refused after 1.5 s, request 2 is accepted after 3 s; there is no request 3
        wiremock.stubFor(sendRequest()
                .inScenario("first-fails")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(graphError(400, 100, "Invalid parameter").withFixedDelay(1500))
                .willSetStateTo("recovered"));
        wiremock.stubFor(sendRequest()
                .inScenario("first-fails")
                .whenScenarioStateIs("recovered")
                .willReturn(accepted("wamid.R", Fixtures.PHONE).withFixedDelay(3000)));
        WhatsappAccount account = plugin.getAccount();
        Map<String, Object> params = Map.of("to", Fixtures.PHONE, "text", "retry", "idempotencyKey", "failed-first");
        Callable<Object> send = () -> {
            try {
                return WhatsappActions.execute(account, params, true, Set.of()).get("messageId");
            } catch (WhatsappApiException refused) {
                return "refused";
            }
        };

        // A sends first and holds the key's lock while it waits for the refusal
        Sender a = new Sender("sender-A", send);
        a.thread.start();
        awaitRequests(1);
        // B and C arrive while A holds the lock: both wait for it
        Sender b = new Sender("sender-B", send);
        Sender c = new Sender("sender-C", send);
        b.thread.start();
        c.thread.start();
        awaitBlocked(b.thread);
        awaitBlocked(c.thread);
        // A fails, B or C sends the second request, and A is gone: this is the window in which the lock used to be
        // dropped from the map while B and C still waited for it
        awaitRequests(2);
        assertThat(a.result.get(10, TimeUnit.SECONDS)).isEqualTo("refused");
        // D arrives now, while the accepted send is in flight, and must wait for it like B and C
        Sender d = new Sender("sender-D", send);
        d.thread.start();
        awaitBlocked(d.thread);

        assertThat(b.result.get(20, TimeUnit.SECONDS)).isEqualTo("wamid.R");
        assertThat(c.result.get(20, TimeUnit.SECONDS)).isEqualTo("wamid.R");
        assertThat(d.result.get(20, TimeUnit.SECONDS)).isEqualTo("wamid.R");
        wiremock.verify(2, postRequestedFor(urlEqualTo(SEND_PATH)));
        assertThat(account.lockedKeys()).as("no lock entry is left behind").isZero();
    }

    /** A thread that runs one send; its outcome is the future. */
    private static final class Sender {
        final FutureTask<Object> result;
        final Thread thread;

        Sender(String name, Callable<Object> send) {
            this.result = new FutureTask<>(send);
            this.thread = new Thread(result, name);
            this.thread.setDaemon(true);
        }
    }

    private static void awaitBlocked(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != Thread.State.BLOCKED) {
            assertThat(System.nanoTime())
                    .as("%s waits for the lock of its key (state %s)", thread.getName(), thread.getState())
                    .isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    private static void awaitRequests(int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (wiremock.getAllServeEvents().size() < count) {
            assertThat(System.nanoTime())
                    .as("%s requests reached the Graph API stub", count)
                    .isLessThan(deadline);
            Thread.sleep(10);
        }
    }
}
