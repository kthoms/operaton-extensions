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
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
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

    static final StuckBroker STUCK = new StuckBroker();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", "localhost")
                        .port(STUCK.port())
                        .connectTimeout(Duration.ofSeconds(60))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (message, failure) -> FAILED.add(message.topic() + " | " + failure.getMessage()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void theCommitReturnsWhileThePublishIsStuckAndCloseReportsTheUnsentMessages() {
        // the broker never answers the CONNECT: a publish inside the COMMITTED listener would block for 60 s
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (String topic : List.of("stuck/one", "stuck/two", "stuck/three")) {
                engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "send-connector",
                                Variables.putValue("topic", topic).putValue("payload", "secret-body"));
            }
        });
        // the committed commands finished; the first message is on the wire, the others wait for the only thread
        await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);
        assertThat(FAILED).isEmpty();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("send-connector")
                        .finished()
                        .count())
                .isEqualTo(3);

        // close() returns within its bounds although the running send is stuck: it interrupts it
        assertTimeoutPreemptively(Duration.ofSeconds(15), PLUGIN::close);
        STUCK.close();

        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("stuck/one"))
                .anySatisfy(f -> assertThat(f).contains("stuck/two", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("stuck/three", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
