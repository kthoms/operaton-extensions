/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** {@code THROW} with several events in one transaction: all are handled, the first rejection is thrown last. */
@Deployment(resources = "bpmn/emit.bpmn")
class ThrowOneListenerPerTransactionTest {

    /** Accepts connections and never answers: a send to it occupies its sender thread until the request times out. */
    private static final ServerSocket STUCK = open();

    private static ServerSocket open() {
        try {
            return new ServerSocket(0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot find a free port", e);
        }
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setTargets(List.of(CloudEventTarget.builder("stuck")
                .url("http://localhost:" + STUCK.getLocalPort() + "/events")
                .defaultSource("/operaton/orders")
                .requestTimeout(Duration.ofSeconds(50))
                .maxAttempts(1)
                .build()));
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        return plugin;
    });

    @AfterAll
    static void closeSocket() throws IOException {
        STUCK.close();
    }

    @Test
    void everyEventOfOneTransactionIsHandledAndTheFirstRejectionIsThrownAfterAll() {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        // saturate the one sender thread and the one queue place: the first rejected event shows both are taken
        boolean saturated = false;
        for (int i = 0; i < 5 && !saturated; i++) {
            try {
                runtime.startProcessInstanceByKey("emit-delegate", Map.of("type", "com.acme.fill", "id", "fill-" + i));
            } catch (CloudEventDeliveryException e) {
                saturated = true;
            }
        }
        assertThat(saturated).isTrue();

        // three events in one transaction, all rejected: the engine stops at the first listener that throws, so
        // with one listener per event only multi-1 would be reported
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("emit-three"))
                .isInstanceOf(CloudEventDeliveryException.class)
                .hasMessageContaining("multi-1")
                .hasMessageContaining("was not queued for sending")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .hasSize(2)
                        .satisfiesExactly(
                                s -> assertThat(s).hasMessageContaining("multi-2"),
                                s -> assertThat(s).hasMessageContaining("multi-3")));
        assertThat(AfterCommitBuffer.pending()).isZero();
        // the commit stays
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("emit-three")
                        .count())
                .isEqualTo(1);
    }
}
