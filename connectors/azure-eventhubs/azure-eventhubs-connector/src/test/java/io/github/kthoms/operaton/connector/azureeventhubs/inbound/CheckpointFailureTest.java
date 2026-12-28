/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureeventhubs.EngineSupport;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A round that fails after its events reached the engine, through the real client: the checkpoint container is deleted
 * while the consumer runs. The Event Hubs client never hands such a failure to {@code processError}; the consumer
 * counts it itself, and the round is not checkpointed.
 */
class CheckpointFailureTest {

    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static final String CONTAINER =
            "cp-fail-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("start-route")
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aRoundWhoseCheckpointStoreIsGoneIsCountedAsAnErrorAndNotCheckpointed() {
        String token = "cpf-" + UUID.randomUUID().toString().substring(0, 8);
        // the outbound tests' events are in this hub too: they start an instance without business key, or are skipped
        InboundSubscription subscription = InboundSubscription.builder("cpfail")
                .connection("azure")
                .eventHub(EmulatorSupport.OUT)
                .consumerGroup("cpfail")
                .checkpointContainer(CONTAINER)
                .startPosition(StartPosition.EARLIEST)
                .startProcess("start-route")
                .businessKey("$.orderId?")
                .variable("payload", "body")
                .onFailure(FailureHandling.SKIP)
                .maxAttempts(1)
                .maxBatchSize(100)
                .maxWaitTime(Duration.ofMillis(500))
                .checkpointTimeout(Duration.ofSeconds(10))
                .build();
        EventHubsProcessConsumer consumer = EventHubsProcessConsumer.create(
                subscription,
                PLUGIN.getRegistry().connection("azure"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                PLUGIN.getRegistry().stringVariableLimit(),
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration(),
                Duration.ofSeconds(20));
        try {
            consumer.start();
            EmulatorSupport.send(EmulatorSupport.OUT, null, "{\"orderId\":\"" + token + "-1\"}");
            await().atMost(Duration.ofSeconds(120)).until(() -> instances(token + "-1") == 1);
            await().atMost(Duration.ofSeconds(30)).until(() -> EmulatorSupport.checkpointBlobs(CONTAINER) >= 1);
            assertThat(consumer.failedRoundCount()).isZero();

            EmulatorSupport.checkpointContainer(CONTAINER).delete();
            long errorsBefore = consumer.errorCount();
            EmulatorSupport.send(EmulatorSupport.OUT, null, "{\"orderId\":\"" + token + "-2\"}");

            // the engine call committed, the round failed on the checkpoint store and was counted
            await().atMost(Duration.ofSeconds(60)).until(() -> consumer.failedRoundCount() >= 1);
            assertThat(instances(token + "-2")).isEqualTo(1);
            assertThat(consumer.errorCount()).isGreaterThan(errorsBefore);
            assertThat(EmulatorSupport.checkpointContainer(CONTAINER).exists()).isFalse();
        } finally {
            consumer.close();
        }
    }
}
