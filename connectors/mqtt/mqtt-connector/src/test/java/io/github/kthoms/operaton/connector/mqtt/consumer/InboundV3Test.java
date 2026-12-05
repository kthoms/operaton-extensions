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
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The inbound side over MQTT 3.1.1: no message properties, the same acknowledgement rules. */
class InboundV3Test {

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin(MosquittoBroker.config("main", MqttVersion.V3_1_1));

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private final List<MqttProcessConsumer> consumers = new ArrayList<>();

    @AfterEach
    void stop() {
        consumers.forEach(MqttProcessConsumer::close);
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private MqttProcessConsumer start(MqttSubscription subscription) {
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                subscription, PLUGIN.getBrokers().get("main"), engine.getRuntimeService(), Duration.ofSeconds(10));
        consumer.start();
        consumers.add(consumer);
        return consumer;
    }

    private void awaitFinished(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void messageStartsAProcessAndMqtt5SourcesHaveNoValue() {
        String topic = MosquittoBroker.unique("v3start");
        start(MqttSubscription.builder("v3start")
                .topicFilter(topic)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("type", "contentType?")
                .variable("topic", "topic")
                .build());

        MosquittoBroker.publish(topic, "{\"orderId\":\"v3-1\"}", 2, false, Map.of());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("v3-1")
                                .count())
                        .isEqualTo(1));
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("v3-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("topic", topic)
                .doesNotContainKey("type");
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void deadLetterCopyHasNoPropertiesButThePayload() {
        String topic = MosquittoBroker.unique("v3dead");
        String dlt = MosquittoBroker.unique("v3dead-dlt");
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(MqttSubscription.builder("v3dead")
                    .topicFilter(topic)
                    .correlateMessage("payment-received")
                    .businessKey("$.orderId")
                    .maxAttempts(1)
                    .deadLetterTopic(dlt)
                    .build());

            MosquittoBroker.publish(topic, "{\"orderId\":\"nobody\"}");

            await().atMost(Duration.ofSeconds(10)).until(() -> !dead.messages().isEmpty());
            assertThat(Collector.text(dead.messages().get(0))).isEqualTo("{\"orderId\":\"nobody\"}");
            assertThat(dead.messages().get(0).getUserProperties().asList()).isEmpty();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void unacknowledgedMessageIsRedeliveredToTheNextConsumer() {
        String topic = MosquittoBroker.unique("v3redeliver");
        MqttSubscription subscription = MqttSubscription.builder("v3redeliver")
                .topicFilter(topic)
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .maxAttempts(1000)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .build();
        MqttProcessConsumer first = start(subscription);
        MosquittoBroker.publish(topic, "{\"orderId\":\"v3-later\"}", 1, false, Map.of());
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(first::isRunning);
        first.close();

        ProcessInstance waiting = engine.getRuntimeService().startProcessInstanceByKey("wait-message", "v3-later");
        start(subscription);

        awaitFinished(waiting);
    }

    @Test
    void startingADeadLetteringSubscriptionOnMqtt311WarnsThatARefusalCannotBeDetected() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MqttProcessConsumer.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String dlt = MosquittoBroker.unique("v3warn-dlt");
            start(MqttSubscription.builder("v3warn")
                    .topicFilter(MosquittoBroker.unique("v3warn"))
                    .startProcess("wait-task")
                    .deadLetterTopic(dlt)
                    .build());
            start(MqttSubscription.builder("v3quiet")
                    .topicFilter(MosquittoBroker.unique("v3quiet"))
                    .startProcess("wait-task")
                    .onPoison(PoisonHandling.DISCARD)
                    .build());

            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN
                            && event.getFormattedMessage().contains("cannot be detected"))
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("'v3warn'")
                            .contains("MQTT 3.1.1")
                            .contains("cannot be detected")
                            .contains(dlt));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void startingAnMqtt311SubscriptionWarnsThatTheBrokersMessageSizeLimitMustBeSet() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MqttProcessConsumer.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            start(MqttSubscription.builder("v3size")
                    .topicFilter(MosquittoBroker.unique("v3size"))
                    .startProcess("wait-task")
                    .onPoison(PoisonHandling.DISCARD)
                    .maxBodyBytes(1234)
                    .build());

            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN
                            && event.getFormattedMessage().contains("maximum packet size"))
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("'v3size'")
                            .contains("MQTT 3.1.1")
                            .contains("1234")
                            .contains("message_size_limit"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void onMqtt311AMessageAboveTheLimitIsStoppedAfterReceiptAndDeadLettered() {
        String topic = MosquittoBroker.unique("v3over");
        String dlt = MosquittoBroker.unique("v3over-dlt");
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            start(MqttSubscription.builder("v3over")
                    .topicFilter(topic)
                    .startProcess("wait-task")
                    .maxBodyBytes(16)
                    .deadLetterTopic(dlt)
                    .build());

            MosquittoBroker.publish(topic, "x".repeat(200));

            await().atMost(Duration.ofSeconds(10)).until(() -> !dead.messages().isEmpty());
            assertThat(dead.messages().get(0).getPayloadAsBytes()).isEmpty();
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }
}
