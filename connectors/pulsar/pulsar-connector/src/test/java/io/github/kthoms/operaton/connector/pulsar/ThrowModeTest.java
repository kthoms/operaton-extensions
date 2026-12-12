/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException;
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
import org.operaton.bpm.engine.variable.Variables;

/**
 * {@code failure-mode: THROW}  driven through a real engine commit: a
 * message that cannot be queued for sending reaches the caller of the engine command, the commit stays. A publish that
 * fails on a sender thread is only logged.
 */
class ThrowModeTest {

    static final StuckEndpoint STUCK = new StuckEndpoint();
    static final PulsarConnectorPlugin PLUGIN = stuck();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        STUCK.close();
    }

    private static PulsarConnectorPlugin stuck() {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(STUCK.url());
        plugin.setClientProperties(Map.of("operationTimeoutMs", "60000", "connectionTimeoutMs", "60000"));
        plugin.setSendTimeoutMillis(60_000);
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureMode(io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureMode.THROW);
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/produce-connector.bpmn")
    void aMessageThatCannotBeQueuedIsThrownToTheCallerAfterTheCommit() {
        RuntimeService runtime = engine.getRuntimeService();

        // one thread and one queue place: the first message is taken by the sender thread (it connects to the stuck
        // server), the second fills the queue, the third is rejected. The second is started only after the sender
        // took the first, or the first would still sit in the queue and the second would be the rejected one.
        List<RuntimeException> rejected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            try {
                runtime.startProcessInstanceByKey(
                        "produce-connector",
                        Variables.putValue("topic", "thrown-" + i).putValue("payload", "x"));
            } catch (RuntimeException e) {
                rejected.add(e);
            }
            if (i == 0) {
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);
            }
        }

        assertThat(rejected).hasSize(1);
        assertThat(rejected)
                .allSatisfy(e -> assertThat(e)
                        .hasStackTraceContaining(PulsarDeliveryException.class.getName())
                        .hasStackTraceContaining("was not queued"));
        // the transactions committed all the same
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("produce-connector")
                        .finished()
                        .count())
                .isEqualTo(3);
    }
}
