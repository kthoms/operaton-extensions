/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * {@code THROW}: an event that cannot be queued for sending reaches the caller of the engine command, the commit
 * stays.
 */
@Deployment(resources = "bpmn/emit.bpmn")
class DeliveryFailureModeTest {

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
                .requestTimeout(Duration.ofSeconds(2))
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
    void anEventThatCannotBeQueuedIsThrownToTheCallerAfterTheCommit() {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        long before = runtime.createProcessInstanceQuery()
                .processDefinitionKey("emit-delegate")
                .count();

        // one thread and one queue place: of three events that all wait on the stuck receiver at most two fit
        List<RuntimeException> rejected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            try {
                runtime.startProcessInstanceByKey(
                        "emit-delegate", Map.of("type", "com.acme.order.shipped", "id", "stuck-" + i));
            } catch (RuntimeException e) {
                rejected.add(e);
            }
        }

        assertThat(rejected).isNotEmpty();
        assertThat(rejected)
                .allSatisfy(e -> assertThat(e)
                        .isInstanceOf(CloudEventDeliveryException.class)
                        .hasMessageContaining("was not queued for sending"));
        // the transactions committed all the same
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("emit-delegate")
                        .count())
                .isEqualTo(before + 3);
    }
}
