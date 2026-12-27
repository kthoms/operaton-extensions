/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.azureeventhubs.outbound.AzureDeliveryException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Closing the plugin right after commits whose after-commit sends are still in flight: closing waits for them (bounded
 * by the send timeout) before it closes the producers, so a graceful shutdown does not lose committed events.
 */
class AfterCommitCloseTest {

    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AzureEventHubsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureEventHubsConnectorPlugin plugin() {
        AzureEventHubsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setDeliveryFailureHandler((message, failure) -> FAILURES.add(failure));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void closeRightAfterTheCommitsStillSendsEveryCommittedEvent() {
        String token = "tok-" + UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            List<String> batch = new ArrayList<>();
            for (int j = 0; j < 4; j++) {
                batch.add("{\"token\":\"" + token + "\",\"n\":\"" + i + "-" + j + "\"}");
            }
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "eventhubs-send",
                            Variables.putValue("eventHub", EmulatorSupport.OUT)
                                    .putValue("messages", batch)
                                    .putValue("partitionKey", "close-" + i));
        }

        long begin = System.nanoTime();
        PLUGIN.close();

        // bounded by the send timeout (20 s) plus the bounded close of the producers (10 s)
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(32));
        assertThat(FAILURES).isEmpty();
        assertThat(EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 20)).hasSize(20);
    }
}
