/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The after-commit publish runs on the plugin's own sender threads: the engine command that committed returns although
 * the broker does not answer, and closing the plugin reports every message that was still unsent.
 */
class AfterCommitNonBlockingTest {

    static final StuckEndpoint STUCK = new StuckEndpoint();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final PulsarConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static PulsarConnectorPlugin plugin() {
        PulsarConnectorPlugin plugin = new PulsarConnectorPlugin();
        plugin.setServiceUrl(STUCK.url());
        plugin.setClientProperties(Map.of("operationTimeoutMs", "60000", "connectionTimeoutMs", "60000"));
        plugin.setSendTimeoutMillis(60_000);
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> FAILED.add(message.topic() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/produce-connector.bpmn")
    void theCommitReturnsWhileThePublishIsStuckAndCloseReportsTheUnsentMessages() {
        // the broker never answers the connection: a publish inside the COMMITTED listener would block for 60 s
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (String topic : List.of("stuck-one", "stuck-two", "stuck-three")) {
                engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "produce-connector",
                                Variables.putValue("topic", topic).putValue("payload", "secret-body"));
            }
        });
        // the committed commands finished; the first message is on the wire, the others wait for the only thread
        await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);
        assertThat(FAILED).isEmpty();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("produce-connector")
                        .finished()
                        .count())
                .isEqualTo(3);

        // close() returns within its bounds although the running send is stuck: it interrupts it
        assertTimeoutPreemptively(Duration.ofSeconds(15), PLUGIN::close);
        STUCK.close();

        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("stuck-one"))
                .anySatisfy(f -> assertThat(f).contains("stuck-two", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("stuck-three", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
