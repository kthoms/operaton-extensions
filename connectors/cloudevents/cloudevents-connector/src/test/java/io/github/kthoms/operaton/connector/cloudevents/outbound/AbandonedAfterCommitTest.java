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
import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Closing the plugin while sends are still queued reports every unsent event to the failure handler. */
@Deployment(resources = "bpmn/emit.bpmn")
class AbandonedAfterCommitTest {

    static final WireMockServer RECEIVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final CloudEventsConnectorPlugin PLUGIN = new CloudEventsConnectorPlugin();

    static {
        RECEIVER.start();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        PLUGIN.setTargets(List.of(CloudEventTarget.builder("crm")
                .url("http://localhost:" + RECEIVER.port() + "/events")
                .defaultSource("/operaton/orders")
                .maxAttempts(1)
                .build()));
        PLUGIN.setAfterCommitThreads(1);
        PLUGIN.setAfterCommitShutdownTimeoutMillis(300);
        PLUGIN.setDeliveryFailureHandler(
                (description, failure) -> FAILED.add(description + " | " + failure.getMessage()));
        return PLUGIN;
    });

    @AfterAll
    static void stop() {
        RECEIVER.stop();
    }

    @Test
    void everyEventStillQueuedAtShutdownIsReportedWithItsIdAndTarget() {
        RECEIVER.stubFor(post(urlEqualTo("/events"))
                .willReturn(aResponse().withStatus(202).withFixedDelay(5000)));
        for (String id : List.of("q-1", "q-2", "q-3")) {
            engine.getProcessEngine()
                    .getRuntimeService()
                    .startProcessInstanceByKey("emit-delegate", Map.of("type", "com.acme.order.shipped", "id", id));
        }
        // the first one is on the wire, the other two wait for the only sender thread
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))
                        .isEmpty());

        PLUGIN.close();

        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "'crm'", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "'crm'", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
