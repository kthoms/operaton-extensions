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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttProcessConsumer;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real broker: the default 2000 (the width
 * of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The variables are read back after a
 * user task, so the flush is real. The connector writes text to variables only for inbound subscriptions (the publish
 * delegate writes a boolean).
 */
class StringVariableLimitEngineTest {

    private static MqttConnectorPlugin plugin(Integer limit) {
        MqttConnectorPlugin plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, MqttConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/wait-task.bpmn")
                .deploy();
        return engine;
    }

    private static void assertString(ProcessEngine engine, String instanceId, String variable, String expected) {
        TypedValue stored = engine.getRuntimeService().getVariableTyped(instanceId, variable);
        assertThat(stored).isInstanceOf(StringValue.class);
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    private static void assertJsonObject(ProcessEngine engine, String instanceId, String variable, String expected) {
        TypedValue stored = engine.getRuntimeService().getVariableTyped(instanceId, variable);
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stored.getValue()).isEqualTo(expected);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instanceId)
                        .variableName(variable)
                        .singleResult()
                        .getValue())
                .isEqualTo(expected);
    }

    private static MqttSubscription.Builder subscription(String topic, String dlt) {
        return MqttSubscription.builder("limit")
                .topicFilter(topic)
                .startProcess("wait-task")
                .deadLetterTopic(dlt)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(400));
    }

    private static void awaitInstances(ProcessEngine engine, long count) {
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .count())
                        .isEqualTo(count));
    }

    private static String onlyInstance(ProcessEngine engine) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .singleResult()
                .getId();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        assertThatThrownBy(() -> plugin(limit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        MqttConnectorPlugin plugin = plugin(limit);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            plugin.close();
        }
    }

    @ParameterizedTest(name = "{0}: a payload of {1} characters is a string: {2}")
    @CsvSource({
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void anInboundPayloadUpToTheLimitIsAStringAndALongerOneAJsonObjectValueAndIsNeverRefused(
            String limitName, int length, boolean string) {
        String topic = MosquittoBroker.unique("limit/in");
        String dlt = MosquittoBroker.unique("limit/dlt");
        String body = "b".repeat(length);
        MqttConnectorPlugin plugin = plugin("raised".equals(limitName) ? 4000 : null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("mqtt-limit-in-" + limitName + "-" + length, plugin, true);
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            MosquittoBroker.publish(topic, body);

            awaitInstances(engine, 1);
            if (string) {
                assertString(engine, onlyInstance(engine), "text", body);
            } else {
                assertJsonObject(engine, onlyInstance(engine), "text", body);
            }
            assertThat(dead.messages())
                    .as("the message is never dead-lettered for its length")
                    .isEmpty();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anInboundJsonFieldOverTheLimitIsAJsonObjectValueToo() {
        String topic = MosquittoBroker.unique("limit/json");
        String dlt = MosquittoBroker.unique("limit/json-dlt");
        String field = "f".repeat(2500);
        MqttConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("note", "$.note").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("mqtt-limit-in-json", plugin, true);
        try {
            MosquittoBroker.publish(topic, "{\"note\":\"" + field + "\"}");

            awaitInstances(engine, 1);
            assertJsonObject(engine, onlyInstance(engine), "note", field);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void withoutAJsonSerializerALongInboundPayloadIsDeadLetteredWithTheReasonAndAShortOneRuns() {
        String topic = MosquittoBroker.unique("limit/nospin");
        String dlt = MosquittoBroker.unique("limit/nospin-dlt");
        MqttConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("mqtt-limit-in-nospin", plugin, false);
        try (Collector dead = MosquittoBroker.collect(dlt)) {
            MosquittoBroker.publish(topic, "b".repeat(2001));
            MosquittoBroker.publish(topic, "b".repeat(2000));

            await().atMost(Duration.ofSeconds(10)).until(() -> dead.messages().size() == 1);
            Mqtt5Publish letter = dead.messages().get(0);
            assertThat(Collector.property(letter, MqttProcessConsumer.DLT_REASON))
                    .contains("variable 'text' cannot be stored")
                    .contains("a text of 2001 characters")
                    .contains("operaton-spin-dataformat-json-jackson");
            awaitInstances(engine, 1);
            assertString(engine, onlyInstance(engine), "text", "b".repeat(2000));
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private List<String> startWarnings(boolean spin) {
        String topic = MosquittoBroker.unique("limit/warn");
        String dlt = topic + "-dlt";
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(MqttConnectorPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        MqttConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("mqtt-limit-warn-" + spin, plugin, spin);
        try {
            return appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
        } finally {
            logger.detachAppender(appender);
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anEngineWithoutAJsonSerializerWarnsOnceAtStartWhenSubscriptionsExist() {
        assertThat(startWarnings(false))
                .filteredOn(message -> message.contains("no JSON serializer"))
                .hasSize(1)
                .allSatisfy(message -> assertThat(message)
                        .contains("1 subscription(s)")
                        .contains("string-variable-limit (2000)")
                        .contains("set string-variable-limit to 4000"));
    }

    @Test
    void anEngineWithAJsonSerializerDoesNotWarn() {
        assertThat(startWarnings(true)).noneMatch(message -> message.contains("no JSON serializer"));
    }
}
