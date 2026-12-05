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

import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side over MQTT 3.1.1: no message properties, and a request for one is an error, not a silent drop. */
class PublishV3Test {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin(MosquittoBroker.config("main", MqttVersion.V3_1_1));

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void connectorPublishesWithoutProperties() {
        String topic = MosquittoBroker.unique("v3");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-connector",
                            Variables.putValue("topic", topic)
                                    .putValue("payload", java.util.Map.of("a", 1))
                                    .putValue("qos", 2));

            await().atMost(Duration.ofSeconds(10))
                    .until(() -> !collector.messages().isEmpty());
            Mqtt5Publish message = collector.messages().get(0);
            assertThat(Collector.text(message)).isEqualTo("{\"a\":1}");
            assertThat(message.getQos().getCode()).isEqualTo(2);
            assertThat(message.getContentType()).isEmpty();
            assertThat(message.getUserProperties().asList()).isEmpty();
        }
    }

    @Test
    @Deployment(resources = "bpmn/send-connector-v5.bpmn")
    void anMqtt5ParameterIsRejectedForAnMqtt3Broker() {
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "send-connector-v5", Variables.putValue("topic", "a").putValue("payload", "x")))
                .hasStackTraceContaining("needs MQTT 5, but the broker is configured for MQTT 3.1.1");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void aMessageThatMqtt311CannotCarryFailsAsADeliveryExceptionNotAsARawException() {
        var publisher = PLUGIN.getBrokers().get("main").publisher();

        assertThatThrownBy(() -> publisher.publishNow(
                        OutboundMessage.builder("a/b").contentType("text/plain").build()))
                .isInstanceOf(MqttDeliveryException.class)
                .hasMessageContaining("MQTT 3.1.1 has no message properties")
                .satisfies(
                        e -> assertThat(((MqttDeliveryException) e).isRefused()).isTrue());
    }
}
