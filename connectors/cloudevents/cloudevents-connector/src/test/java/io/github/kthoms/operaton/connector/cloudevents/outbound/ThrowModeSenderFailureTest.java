/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import io.github.kthoms.operaton.connector.cloudevents.LogCapture;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** {@code THROW}: a delivery that fails on a sender thread is only logged, nobody is waiting for it. */
@Deployment(resources = "bpmn/emit.bpmn")
class ThrowModeSenderFailureTest {

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("cannot find a free port", e);
        }
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setTargets(List.of(CloudEventTarget.builder("down")
                .url("http://localhost:" + closedPort + "/events")
                .defaultSource("/operaton/orders")
                .maxAttempts(2)
                .initialBackoff(Duration.ofMillis(10))
                .build()));
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        return plugin;
    });

    @Test
    void aDeliveryThatFailsOnASenderThreadIsLoggedAndNeverFailsTheCommittedCommand() {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();

        try (LogCapture log = new LogCapture()) {
            runtime.startProcessInstanceByKey(
                    "emit-delegate", Map.of("type", "com.acme.order.shipped", "id", "lost-async"));

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(log.text())
                            .contains("lost-async")
                            .contains("was NOT delivered after the engine transaction committed")
                            .contains("after 2 attempts"));
        }
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("emit-delegate")
                        .count())
                .isPositive();
    }
}
