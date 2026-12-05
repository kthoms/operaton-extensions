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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttConnectionException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * A broker that refuses a subscription (SUBACK with an error code, here through Mosquitto's dynamic security plugin:
 * anonymous clients may subscribe to {@code open/#} only): the start fails loudly and the failure is fatal, as the
 * README says, on MQTT 5 and on 3.1.1.
 */
class RefusedSubscriptionTest {

    private static final String DYNSEC = """
            {
              "defaultACLAccess": {
                "publishClientToBroker": true,
                "publishBrokerToClient": true,
                "subscribe": false,
                "unsubscribe": true
              },
              "clients": [],
              "groups": [
                {"groupname": "anon", "roles": [{"rolename": "open", "priority": 0}], "clients": []}
              ],
              "anonymousGroup": "anon",
              "roles": [
                {
                  "rolename": "open",
                  "acls": [
                    {"acltype": "subscribePattern", "topic": "open/#", "priority": 0, "allow": true}
                  ]
                }
              ]
            }
            """;

    @SuppressWarnings("resource")
    private static final GenericContainer<?> BROKER = new GenericContainer<>(MosquittoBroker.IMAGE)
            .withExposedPorts(1883)
            .withCopyToContainer(Transferable.of("""
                            listener 1883
                            allow_anonymous true
                            plugin /usr/lib/mosquitto_dynamic_security.so
                            plugin_opt_config_file /mosquitto/config/dynamic-security.json
                            """), "/mosquitto/config/mosquitto.conf")
            .withCopyToContainer(Transferable.of(DYNSEC), "/mosquitto/config/dynamic-security.json")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

    static {
        BROKER.start();
    }

    private static BrokerConfig config(String name, MqttVersion version) {
        return BrokerConfig.builder(name, BROKER.getHost())
                .port(BROKER.getMappedPort(1883))
                .version(version)
                .clientIdPrefix(MosquittoBroker.unique("refused"))
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of("v5", config("v5", MqttVersion.V5), "v3", config("v3", MqttVersion.V3_1_1)));
        plugin.setDefaultBroker("v5");
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private void assertRefused(String broker, String filter) {
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                MqttSubscription.builder("refused-" + broker)
                        .topicFilter(filter)
                        .startProcess("wait-task")
                        .onPoison(PoisonHandling.DISCARD)
                        .build(),
                PLUGIN.getBrokers().get(broker),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));
        try {
            assertThatThrownBy(consumer::start)
                    .as("broker %s, filter %s", broker, filter)
                    .isInstanceOf(MqttConnectionException.class)
                    .hasMessageContaining("subscribe to '" + filter + "'")
                    .hasMessageContaining("SUBACK")
                    .satisfies(e -> assertThat(((MqttConnectionException) e).isFatal())
                            .as("a refused subscription is not retried")
                            .isTrue());
            assertThat(consumer.isRunning()).isFalse();
        } finally {
            consumer.close();
        }
    }

    @Test
    void aRefusedSubscriptionFailsTheStartFatallyOnMqtt5() {
        assertRefused("v5", "denied/in");
    }

    @Test
    void aRefusedSubscriptionFailsTheStartFatallyOnMqtt311() {
        assertRefused("v3", "denied/in");
    }

    @Test
    void anAllowedSubscriptionStarts() {
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                MqttSubscription.builder("allowed")
                        .topicFilter("open/in")
                        .startProcess("wait-task")
                        .onPoison(PoisonHandling.DISCARD)
                        .build(),
                PLUGIN.getBrokers().get("v5"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));
        try {
            consumer.start();
            assertThat(consumer.isConnected()).isTrue();
        } finally {
            consumer.close();
        }
    }
}
