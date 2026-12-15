/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttPublisher;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin drains the sender threads: every message that was queued reaches the broker before
 * {@code close()} returns, and a publisher handle that was handed out earlier refuses further messages.
 */
class AfterCommitDrainTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAfterCommitThreads(1);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> FAILED.add(message.topic() + " | " + failure.getMessage()));
        return plugin;
    }

    private static void sendInOneCommand(MqttPublisher publisher, String prefix, int count) {
        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            for (int i = 0; i < count; i++) {
                publisher.publishAfterCommit(
                        OutboundMessage.builder(prefix + "/m" + i).text("x").build());
            }
            return null;
        });
    }

    @Test
    void closeWaitsForTheQueuedMessagesAndAHandedOutPublisherThenRefusesMessages() {
        String prefix = MosquittoBroker.unique("drain");
        MqttPublisher publisher = PLUGIN.getBrokers().get("main").publisher();
        try (Collector collector = MosquittoBroker.collect(prefix + "/#")) {
            // one command, 40 messages: the commit only queues them
            sendInOneCommand(publisher, prefix, 40);
            PLUGIN.close();

            // close() returned: the sender threads delivered (and the broker acknowledged) everything they had accepted
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> collector.messages().size() == 40);
            assertThat(FAILED).isEmpty();

            // the closed sender refuses in the command, before it commits: nothing is sent
            assertThatThrownBy(() -> sendInOneCommand(publisher, prefix + "-late", 1))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("closed");
            assertThat(FAILED).isEmpty();
        }
    }
}
