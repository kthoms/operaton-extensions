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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.cloudevents.core.builder.CloudEventBuilder;
import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * An Error thrown by the failure handler during close() skips neither the other abandoned messages nor the wait for
 * the interrupted running send; it is rethrown after them.
 */
@Deployment(resources = "bpmn/emit.bpmn")
class AbandonedErrorAfterCommitTest {

    static final WireMockServer RECEIVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    /** Records the report; the handler of the second event fails with an Error, as a broken handler may. */
    static void failAndThrow(String entry) {
        FAILED.add(entry);
        if (entry.contains("q-2") && entry.contains("engine shut down")) {
            throw new InternalError("handler broke");
        }
    }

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
                (description, failure) -> failAndThrow(description + " | " + failure.getMessage()));
        return PLUGIN;
    });

    @AfterAll
    static void stop() {
        RECEIVER.stop();
    }

    @Test
    void withAnErrorOfTheHandlerEveryEventStillQueuedAtShutdownIsReportedWithItsIdAndTarget() {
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

        CloudEventSender sender = PLUGIN.getTargets().get("crm");
        assertThatThrownBy(PLUGIN::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "'crm'", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "'crm'", "engine shut down"));
        // the Error of the handler for q-2 did not skip q-3: both are reported exactly once
        assertThat(FAILED).filteredOn(f -> f.contains("q-2")).hasSize(1);
        assertThat(FAILED).filteredOn(f -> f.contains("q-3")).hasSize(1);
        // the HTTP client threads of the senders were still released although the drain threw
        assertThatThrownBy(() -> sender.send(
                        CloudEventBuilder.v1()
                                .withId("after-close")
                                .withType("com.acme.test")
                                .withSource(URI.create("/test"))
                                .build(),
                        EncodingMode.STRUCTURED))
                .isInstanceOf(RuntimeException.class);
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
