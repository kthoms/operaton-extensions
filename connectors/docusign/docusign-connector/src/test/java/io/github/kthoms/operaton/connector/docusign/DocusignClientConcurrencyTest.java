/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
}
