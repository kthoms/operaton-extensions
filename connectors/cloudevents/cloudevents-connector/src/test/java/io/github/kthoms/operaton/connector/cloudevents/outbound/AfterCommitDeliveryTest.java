/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * An {@code AFTER_COMMIT} send must not run inside the engine's transaction listener: the engine fires it before it
 * closes the command's database connection, so retries and back-off sleeps there would hold a pooled connection and
 * the job thread for as long as the receiver is down. The committing command returns at once; the sender threads
 * deliver, retry and report.
 */
@Deployment(resources = "bpmn/emit.bpmn")
class AfterCommitDeliveryTest {

    static final WireMockServer RECEIVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    static {
        RECEIVER.start();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setTargets(List.of(CloudEventTarget.builder("main")
                .url("http://localhost:" + RECEIVER.port() + "/events")
                .defaultSource("/operaton/orders")
                .maxAttempts(3)
                .initialBackoff(Duration.ofMillis(100))
                .build()));
        plugin.setDeliveryFailureHandler((description, failure) -> FAILED.add(description));
        plugin.setAfterCommitThreads(2);
        return plugin;
    });

    @AfterAll
    static void stop() {
        RECEIVER.stop();
    }

    @BeforeEach
    void reset() {
        RECEIVER.resetAll();
        FAILED.clear();
    }

    @Test
    void theCommittingCommandDoesNotWaitForADownReceiverAndTheEventArrivesWhenItRecovers() {
        // the receiver is down: the first attempt takes three seconds and fails with 503, then it recovers
        RECEIVER.stubFor(post(urlEqualTo("/events"))
                .inScenario("outage")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503).withFixedDelay(3000))
                .willSetStateTo("recovered"));
        RECEIVER.stubFor(post(urlEqualTo("/events"))
                .inScenario("outage")
                .whenScenarioStateIs("recovered")
                .willReturn(aResponse().withStatus(202)));
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();

        long start = System.nanoTime();
        runtime.startProcessInstanceByKey("emit-delegate", Map.of("type", "com.acme.order.shipped", "id", "late-1"));
        Duration commandTime = Duration.ofNanos(System.nanoTime() - start);

        // sending inside the listener would have taken the 3 s of the first attempt plus the back-off
        assertThat(commandTime).isLessThan(Duration.ofSeconds(2));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events"))))
                        .hasSize(2));
        var requests = RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")));
        assertThat(requests).extracting(r -> r.getHeader("ce-id")).containsOnly("late-1");
        assertThat(FAILED).isEmpty();
        // a normal commit delivered with the buffer registered, and nothing stays buffered
        assertThat(AfterCommitBuffer.pending()).isZero();
    }

    @Test
    void anExhaustedRetryBudgetReachesTheFailureHandlerFromTheSenderThread() {
        RECEIVER.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(500)));
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();

        runtime.startProcessInstanceByKey("emit-delegate", Map.of("type", "com.acme.order.shipped", "id", "gone-1"));

        await().atMost(Duration.ofSeconds(10)).until(() -> FAILED.size() == 1);
        assertThat(FAILED.get(0)).contains("gone-1").contains("'main'");
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))).hasSize(3);
    }
}
