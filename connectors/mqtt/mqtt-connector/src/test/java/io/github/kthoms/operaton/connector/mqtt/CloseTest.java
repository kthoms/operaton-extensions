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
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBroker;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** After the plugin is closed nothing reconnects silently: the connector and the brokers fail loudly. */
class CloseTest {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void aClosedPluginIsUnwiredFromTheConnectorAndItsBrokersRefuseToReconnect() {
        String topic = MosquittoBroker.unique("closed");
        MqttBroker broker = PLUGIN.getBrokers().get("main");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-connector", Variables.putValue("topic", topic).putValue("payload", "before"));
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> collector.messages().size() == 1);

            PLUGIN.close();

            // the connector no longer holds the closed brokers
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "send-connector",
                                    Variables.putValue("topic", topic).putValue("payload", "after")))
                    .hasStackTraceContaining("No MQTT broker configured");
            // a handle that was handed out earlier does not reopen its connection
            assertThatThrownBy(() -> broker.publisher()
                            .publishNow(OutboundMessage.builder(topic).build()))
                    .isInstanceOf(MqttDeliveryException.class)
                    .hasMessageContaining("is closed");
            await().during(Duration.ofSeconds(1))
                    .atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(collector.messages()).hasSize(1));
        }
    }

    @Test
    void settersFailOnceTheBrokersExistInsteadOfBeingIgnored() {
        MqttConnectorPlugin plugin = EngineSupport.plugin();
        plugin.getBrokers();
        try {
            assertThatThrownBy(() -> plugin.setDeliveryFailureMode(
                            io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureMode.THROW))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("deliveryFailureMode");
            assertThatThrownBy(() -> plugin.setDefaultBroker("other")).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> plugin.setBrokers(java.util.Map.of())).isInstanceOf(IllegalStateException.class);
        } finally {
            plugin.close();
        }
        // after close() the plugin can be configured again
        plugin.setDefaultBroker("main");
    }
}
