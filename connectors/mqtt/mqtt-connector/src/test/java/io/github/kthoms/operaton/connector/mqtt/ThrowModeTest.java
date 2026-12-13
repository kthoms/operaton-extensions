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

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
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
 * {@code DeliveryFailureMode.THROW} driven through a real engine commit: a message that cannot be queued for sending
 * reaches the caller of the engine command, the commit stays. A publish that fails on a sender thread is only logged.
 */
class ThrowModeTest {

    static final StuckBroker STUCK = new StuckBroker();
    static final MqttConnectorPlugin PLUGIN = stuck();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        STUCK.close();
    }

    private static MqttConnectorPlugin stuck() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", "localhost")
                        .port(STUCK.port())
                        .connectTimeout(Duration.ofSeconds(60))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void aMessageThatCannotBeQueuedIsThrownToTheCallerAfterTheCommit() {
        RuntimeService runtime = engine.getRuntimeService();

        // one thread and one queue place: the first message is taken by the sender thread (it connects to the stuck
        // broker), the second fills the queue, the third is rejected. The second is started only after the sender
        // took the first, or the first would still sit in the queue and the second would be the rejected one.
        List<RuntimeException> rejected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            try {
                runtime.startProcessInstanceByKey(
                        "send-connector",
                        Variables.putValue("topic", "thrown/" + i).putValue("payload", "x"));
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
                        .hasStackTraceContaining(MqttDeliveryException.class.getName())
                        .hasStackTraceContaining("was not queued"));
        // the transactions committed all the same
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("send-connector")
                        .finished()
                        .count())
                .isEqualTo(3);
    }
}
