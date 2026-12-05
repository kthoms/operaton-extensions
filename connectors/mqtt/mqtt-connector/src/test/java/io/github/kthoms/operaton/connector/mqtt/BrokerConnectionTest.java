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
import io.github.kthoms.operaton.connector.mqtt.broker.MqttConnectionException;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttProcessConsumer;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Credentials, unreachable brokers and TLS-less connections against real brokers (and the lack of one). */
class BrokerConnectionTest {

    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of(
                "secured",
                        MosquittoBroker.builder("secured")
                                .port(MosquittoBroker.securedPort())
                                .username("alice")
                                .password("secret")
                                .build(),
                "wrong",
                        MosquittoBroker.builder("wrong")
                                .port(MosquittoBroker.securedPort())
                                .username("alice")
                                .password("not-the-password")
                                .build(),
                "anonymous",
                        MosquittoBroker.builder("anonymous")
                                .port(MosquittoBroker.securedPort())
                                .build(),
                "down",
                        BrokerConfig.builder("down", "localhost")
                                .port(1)
                                .connectTimeout(Duration.ofSeconds(2))
                                .recoveryInterval(Duration.ofMillis(200))
                                .build()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    private static MqttSubscription subscription(String broker) {
        return MqttSubscription.builder("s-" + broker)
                .broker(broker)
                .topicFilter(MosquittoBroker.unique("conn"))
                .startProcess("wait-task")
                .build();
    }

    private static MqttProcessConsumer consumer(String broker) {
        return MqttProcessConsumer.create(
                subscription(broker),
                PLUGIN.getBrokers().get(broker),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));
    }

    @Test
    void correctCredentialsConnect() {
        MqttProcessConsumer consumer = consumer("secured");
        try {
            consumer.start();

            assertThat(consumer.isConnected()).isTrue();
        } finally {
            consumer.close();
        }
    }

    @Test
    void publishWithCorrectCredentialsIsAcknowledged() {
        PLUGIN.getBrokers()
                .get("secured")
                .publisher()
                .publishNow(OutboundMessage.builder("secured/topic").build());
    }

    @Test
    void rejectedCredentialsAreFatalAtStartAndNeverLeakThePassword() {
        MqttProcessConsumer consumer = consumer("wrong");

        assertThatThrownBy(consumer::start)
                .isInstanceOfSatisfying(
                        MqttConnectionException.class,
                        e -> assertThat(e.isFatal()).isTrue())
                .hasMessageContaining("NOT_AUTHORIZED")
                .hasMessageNotContaining("not-the-password");
        assertThat(consumer.isRunning()).isFalse();
    }

    @Test
    void anonymousConnectionToASecuredListenerIsRejected() {
        assertThatThrownBy(consumer("anonymous")::start)
                .isInstanceOfSatisfying(
                        MqttConnectionException.class,
                        e -> assertThat(e.isFatal()).isTrue());
    }

    @Test
    void rejectedCredentialsFailPublishing() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("wrong")
                        .publisher()
                        .publishNow(OutboundMessage.builder("x").build()))
                .isInstanceOf(MqttDeliveryException.class)
                .hasMessageContaining("NOT_AUTHORIZED")
                .hasMessageNotContaining("not-the-password");
    }

    @Test
    void unreachableBrokerDoesNotFailTheStartAndTheConsumerKeepsTrying() {
        MqttProcessConsumer consumer = consumer("down");
        try {
            consumer.start();

            assertThat(consumer.isRunning()).isTrue();
            assertThat(consumer.isConnected()).isFalse();
            await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(consumer::isRunning);
            assertThat(consumer.failures()).isEmpty();
        } finally {
            consumer.close();
        }
        assertThat(consumer.isRunning()).isFalse();
    }
}
