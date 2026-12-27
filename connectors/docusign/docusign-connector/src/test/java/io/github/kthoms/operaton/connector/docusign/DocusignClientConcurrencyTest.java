/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.Test;

/** Round 3: many job executor threads share one client and one token. */
class DocusignClientConcurrencyTest {

    @Test
    void manyThreadsShareOneTokenAndAllSucceed() throws Exception {
        WireMockServer server = TestSupport.startServer();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            TestSupport.stubOAuth(server, 3600);
            server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));
            DocusignClient client = new DocusignClient(TestSupport.config(server), Clock.systemUTC(), Sleeper.real());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return client.getEnvelope(ENVELOPE).status();
                }));
            }
            go.countDown();
            for (Future<String> result : results) {
                assertThat(result.get(20, TimeUnit.SECONDS)).isEqualTo("sent");
            }
            server.verify(1, postRequestedFor(urlPathEqualTo("/oauth/token")));
        } finally {
            pool.shutdownNow();
            server.stop();
        }
    }

    /**
     * A 401 drops the token under the session lock. While another call holds that lock (it is getting a new token, up
     * to two requests long), the wait is bounded by what is left of max-call-duration and fails loudly, instead of
     * waiting as long as the holder takes.
     */
    @Test
    void droppingARefusedTokenWaitsForTheSessionLockNoLongerThanTheCallHasLeft() throws Exception {
        WireMockServer server = TestSupport.startServer();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch release = new CountDownLatch(1);
        try {
            TestSupport.stubOAuth(server, 3600);
            server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));
            String refused = "aaaaaaaa-1111-2222-3333-444444444444";
            server.stubFor(get(urlPathEqualTo(api("/envelopes/" + refused)))
                    .willReturn(aResponse().withStatus(401).withFixedDelay(1000)));
            DocusignConfig config = TestSupport.config(server);
            config.setRequestTimeout(Duration.ofSeconds(2));
            config.setMaxCallDuration(Duration.ofSeconds(2));
            DocusignClient client = new DocusignClient(config, Clock.systemUTC(), Sleeper.real());
            assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent"); // the session exists

            Future<?> refusedCall = pool.submit(() -> client.getEnvelope(refused));
            // the call has its session and waits for the slow 401: WireMock journals the request before it applies
            // the fixed delay, so the journal shows the request while its answer is still pending
            await().atMost(Duration.ofSeconds(5))
                    .until(() -> server.findAll(getRequestedFor(urlPathEqualTo(api("/envelopes/" + refused))))
                                    .size()
                            == 1);
            ReentrantLock lock = sessionLock(client);
            CountDownLatch held = new CountDownLatch(1);
            pool.submit(() -> {
                lock.lock(); // stands for a call that is getting a new token
                try {
                    held.countDown();
                    release.await();
                } finally {
                    lock.unlock();
                }
                return null;
            });
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            assertThatThrownBy(() -> refusedCall.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(DocusignException.class)
                    .hasMessageContaining("another call was still getting the access token")
                    .satisfies(e ->
                            assertThat(((DocusignException) e).isRetryable()).isTrue());
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        } finally {
            release.countDown();
            pool.shutdownNow();
            server.stop();
        }
    }

    private static ReentrantLock sessionLock(DocusignClient client) throws ReflectiveOperationException {
        Field field = DocusignClient.class.getDeclaredField("sessionLock");
        field.setAccessible(true);
        return (ReentrantLock) field.get(client);
    }
}
