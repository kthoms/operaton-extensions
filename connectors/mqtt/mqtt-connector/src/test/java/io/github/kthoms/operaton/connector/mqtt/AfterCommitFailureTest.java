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

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A broker that cannot be reached: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILED_TOPICS = new CopyOnWriteArrayList<>();

    static final MqttConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static MqttConnectorPlugin unreachable() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", "localhost")
                        .port(1)
                        .username("secret-user")
                        .password("s3cr3t")
                        .connectTimeout(Duration.ofSeconds(2))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED_TOPICS.add(message.topic()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-connector", Variables.putValue("topic", "lost").putValue("payload", "x"));

        // the publish runs on a sender thread after the command returned
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(FAILED_TOPICS).containsExactly("lost"));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void publishNowReportsTheFailureWithoutCredentials() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .publishNow(OutboundMessage.builder("q").build()))
                .isInstanceOf(MqttDeliveryException.class)
                .hasMessageContaining("cannot connect to MQTT broker 'main' (localhost:1")
                .hasMessageNotContaining("s3cr3t");
        assertThat(PLUGIN.getBrokers().get("main").config().toString()).doesNotContain("s3cr3t");
    }

    @Test
    void anyExceptionFromTheSendReachesTheFailureHandlerInsteadOfEscapingTheCommit() {
        List<Throwable> reported = new CopyOnWriteArrayList<>();
        io.github.kthoms.operaton.connector.mqtt.broker.MqttSession exploding =
                new io.github.kthoms.operaton.connector.mqtt.broker.MqttSession() {
                    @Override
                    public void connect(boolean cleanStart) {}

                    @Override
                    public void subscribe(String topicFilter, QosLevel qos) {}

                    @Override
                    public boolean isConnected() {
                        return true;
                    }

                    @Override
                    public long epoch() {
                        return 1;
                    }

                    @Override
                    public void publish(OutboundMessage message) {
                        throw new IllegalStateException("unexpected failure of the client");
                    }

                    @Override
                    public void disconnect() {}

                    @Override
                    public void close() {}
                };
        try (var dispatcher = new io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher()) {
            var publisher = new io.github.kthoms.operaton.connector.mqtt.publisher.MqttPublisher(
                    PLUGIN.getBrokers().get("main"),
                    exploding,
                    (message, failure) -> reported.add(failure),
                    dispatcher);

            engine.getProcessEngineConfiguration()
                    .getCommandExecutorTxRequired()
                    .execute(commandContext -> {
                        publisher.publishAfterCommit(
                                OutboundMessage.builder("x").build());
                        return null;
                    });

            await().atMost(Duration.ofSeconds(10)).until(() -> !reported.isEmpty());
            assertThat(reported)
                    .singleElement()
                    .isInstanceOf(MqttDeliveryException.class)
                    .satisfies(e -> assertThat(e.getCause()).hasMessage("unexpected failure of the client"));
        }
    }
}
