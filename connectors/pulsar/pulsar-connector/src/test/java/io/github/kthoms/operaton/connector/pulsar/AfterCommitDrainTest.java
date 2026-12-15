/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin drains the sender threads: every message that was queued reaches the broker before
 * {@code close()} returns, and a closed plugin refuses further use.
 */
class AfterCommitDrainTest {

    static final PulsarBroker BROKER = PulsarBroker.start();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final PulsarConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static PulsarConnectorPlugin plugin() {
        PulsarConnectorPlugin plugin = EngineSupport.plugin(BROKER.serviceUrl());
        plugin.setAfterCommitThreads(1);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED.add(message.topic()));
        return plugin;
    }

    @AfterAll
    static void closeBroker() {
        BROKER.close();
    }

    @Test
    void closeWaitsForTheQueuedMessagesAndThenTheClosedPluginRefusesUse() {
        String topic = PulsarBroker.topic("drain");

        var sender = PLUGIN.getSender();
        // one command, 40 messages: the commit only queues them
        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            for (int i = 0; i < 40; i++) {
                PLUGIN.getSender()
                        .sendAfterCommit(OutboundMessage.builder(topic)
                                .key("k" + i)
                                .value("x".getBytes(StandardCharsets.UTF_8))
                                .build());
            }
            return null;
        });
        PLUGIN.close();

        // close() returned: the sender threads delivered (and the broker acknowledged) everything they had accepted
        await().atMost(Duration.ofSeconds(30))
                .until(() -> BROKER.read(topic, Duration.ofSeconds(1)).size() == 40);
        assertThat(FAILED).isEmpty();
        // a handle handed out before close() refuses later messages in the command, before it commits
        assertThatThrownBy(() -> engine.getProcessEngineConfiguration()
                        .getCommandExecutorTxRequired()
                        .execute(commandContext -> {
                            sender.sendAfterCommit(OutboundMessage.builder(topic)
                                    .value("late".getBytes(StandardCharsets.UTF_8))
                                    .build());
                            return null;
                        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        assertThatThrownBy(PLUGIN::getSender)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        assertThatThrownBy(PLUGIN::getProduceDelegate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }
}
