/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.AzureDeliveryException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Closing the plugin right after commits whose after-commit sends are still in flight: closing waits for them (bounded
 * by the send timeout) before it closes the senders, so a graceful shutdown does not lose committed messages.
 */
class AfterCommitCloseTest {

    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AzureServiceBusConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureServiceBusConnectorPlugin plugin() {
        AzureServiceBusConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setDeliveryFailureHandler((message, failure) -> FAILURES.add(failure));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-sequence.bpmn")
    void closeRightAfterTheCommitsStillSendsEveryCommittedMessage() {
        for (int i = 0; i < 5; i++) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "servicebus-send-sequence",
                            Variables.putValue("queue", "send-close-flush").putValue("count", 4));
        }

        long begin = System.nanoTime();
        PLUGIN.close();

        // bounded by the send timeout (15 s) plus the bounded close of the senders (10 s)
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(27));
        assertThat(FAILURES).isEmpty();
        List<ServiceBusReceivedMessage> received =
                EmulatorSupport.receiveFromQueue("send-close-flush", 20, Duration.ofSeconds(30));
        assertThat(received).hasSize(20);
    }
}
