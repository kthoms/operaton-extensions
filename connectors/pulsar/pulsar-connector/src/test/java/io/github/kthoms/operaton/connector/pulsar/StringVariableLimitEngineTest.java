/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.pulsar.consumer.PulsarProcessConsumer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pulsar.client.api.Message;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real Pulsar broker: the default 2000 (the
 * width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The variables are read back
 * after a user task, so the flush is real. Covers both places the connector writes text: the message id of the
 * produce delegate and the variables an inbound subscription maps from a message.
 */
class StringVariableLimitEngineTest {

    static final PulsarBroker BROKER = PulsarBroker.start();

    @AfterAll
    static void closeBroker() {
        BROKER.close();
    }

    private static PulsarConnectorPlugin plugin(Integer limit) {
        PulsarConnectorPlugin plugin = EngineSupport.plugin(BROKER.serviceUrl());
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, PulsarConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/limit-produce.bpmn")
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
        PulsarConnectorPlugin plugin = plugin(limit);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            plugin.close();
        }
    }

    private static ProcessInstance produce(ProcessEngine engine, String topic) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("topic", topic);
        variables.put("value", "event");
        variables.put("deliveryMode", "IMMEDIATE");
        return engine.getRuntimeService().startProcessInstanceByKey("limit-produce", variables);
    }

    @Test
    void aMessageIdOverTheLimitIsAJsonObjectValueWhenTheEngineCanStoreOne() {
        String topic = PulsarBroker.topic("limit-id");
        PulsarConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("pulsar-limit-id", plugin, true);
        try {
            ProcessInstance instance = produce(engine, topic);

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "sentMessageId");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            assertThat(stored.getValue().toString()).matches("\\d+:\\d+:-?\\d+(:-?\\d+)?");
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anImmediateSendThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String topic = PulsarBroker.topic("limit-id-nospin");
        PulsarConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("pulsar-limit-id-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> produce(engine, topic))
                    .hasStackTraceContaining("Refused the Pulsar operation 'pulsar-produce' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 1")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(BROKER.read(topic, Duration.ofSeconds(1)))
                    .as("nothing was sent: a retry cannot repeat it")
                    .isEmpty();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aSendRunsWithoutSpinAtTheDefaultLimitBecauseTheMessageIdIsShort() {
        String topic = PulsarBroker.topic("limit-id-default");
        PulsarConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("pulsar-limit-id-default-nospin", plugin, false);
        try {
            ProcessInstance instance = produce(engine, topic);

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "sentMessageId");
            assertThat(stored).isInstanceOf(StringValue.class);
            assertThat(BROKER.read(topic, Duration.ofSeconds(1))).hasSize(1);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private static InboundSubscription.Builder subscription(String topic, String dlt) {
        return InboundSubscription.builder("limit")
                .topics(topic)
                .startProcess("wait-task")
                .deadLetterTopic(dlt)
                .retryBackoff(Duration.ofMillis(200));
    }

    private static void awaitInstances(ProcessEngine engine, long count) {
        await().atMost(Duration.ofSeconds(30))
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
        String topic = PulsarBroker.topic("limit-in");
        String dlt = PulsarBroker.topic("limit-in-dlt");
        String body = "b".repeat(length);
        PulsarConnectorPlugin plugin = plugin("raised".equals(limitName) ? 4000 : null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("text", "value").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("pulsar-limit-in-" + limitName + "-" + length, plugin, true);
        try {
            BROKER.send(topic, "k", body);

            awaitInstances(engine, 1);
            if (string) {
                assertString(engine, onlyInstance(engine), "text", body);
            } else {
                assertJsonObject(engine, onlyInstance(engine), "text", body);
            }
            assertThat(BROKER.read(dlt, Duration.ofMillis(500)))
                    .as("the message is never dead-lettered for its length")
                    .isEmpty();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anInboundJsonFieldOverTheLimitIsAJsonObjectValueToo() {
        String topic = PulsarBroker.topic("limit-json");
        String dlt = PulsarBroker.topic("limit-json-dlt");
        String field = "f".repeat(2500);
        PulsarConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("note", "$.note").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("pulsar-limit-in-json", plugin, true);
        try {
            BROKER.send(topic, "k", "{\"note\":\"" + field + "\"}");

            awaitInstances(engine, 1);
            assertJsonObject(engine, onlyInstance(engine), "note", field);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void withoutAJsonSerializerALongInboundPayloadIsDeadLetteredWithTheReasonAndAShortOneRuns() {
        String topic = PulsarBroker.topic("limit-nospin");
        String dlt = PulsarBroker.topic("limit-nospin-dlt");
        PulsarConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("text", "value").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("pulsar-limit-in-nospin", plugin, false);
        try {
            BROKER.send(topic, "long", "b".repeat(2001));
            BROKER.send(topic, "short", "b".repeat(2000));

            awaitInstances(engine, 1);
            assertString(engine, onlyInstance(engine), "text", "b".repeat(2000));
            List<Message<byte[]>> dead = BROKER.read(dlt, Duration.ofSeconds(2));
            assertThat(dead).hasSize(1);
            assertThat(dead.get(0).getProperty(PulsarProcessConsumer.DLT_REASON))
                    .contains("variable 'text' cannot be stored")
                    .contains("a text of 2001 characters")
                    .contains("the engine has no serializer for the data format application/json");
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private List<String> startWarnings(boolean spin) {
        String topic = PulsarBroker.topic("limit-warn");
        String dlt = topic + "-dlt";
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(PulsarConnectorPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        PulsarConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(topic, dlt).variable("text", "value").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("pulsar-limit-warn-" + spin, plugin, spin);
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
