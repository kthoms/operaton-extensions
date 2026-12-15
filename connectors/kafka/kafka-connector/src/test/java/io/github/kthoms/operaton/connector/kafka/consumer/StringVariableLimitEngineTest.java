/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.kafka.EngineSupport;
import io.github.kthoms.operaton.connector.kafka.KafkaBroker;
import io.github.kthoms.operaton.connector.kafka.KafkaConnectorPlugin;
import io.github.kthoms.operaton.connector.kafka.producer.MessageHeader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) fed by a real broker: the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A record text up to the limit is a string
 * variable, one character more is a JSON object value that reads back as the same text; a limit outside 1 to 4000 is
 * refused; an engine without a JSON serializer fails the record loudly and starts nothing.
 */
class StringVariableLimitEngineTest {

    private static ProcessEngine build(String name, KafkaConnectorPlugin plugin, boolean spin) {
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

    private static InboundSubscription subscription(String topic) {
        return InboundSubscription.builder("limit")
                .topics(topic)
                .startProcess("wait-task")
                .variable("body", "value")
                .variable("key", "key")
                .retryBackoff(Duration.ofMillis(200))
                .build();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false",
        "raised, 100000, false"
    })
    void aMappedTextUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String limit, int length, boolean string) {
        String topic = KafkaBroker.topic("limit");
        String body = "x".repeat(length);
        KafkaConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(subscription(topic)));
        if ("raised".equals(limit)) {
            plugin.setStringVariableLimit(4000);
        }
        ProcessEngine engine = build("kafka-limit-" + limit + "-" + length, plugin, true);
        try {
            KafkaBroker.send(topic, "k1", body);
            plugin.startConsumers(engine);

            await().atMost(Duration.ofSeconds(60))
                    .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .processDefinitionKey("wait-task")
                                    .count())
                            .isEqualTo(1));
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("wait-task")
                    .singleResult();

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "body");
            if (string) {
                assertThat(stored).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(stored.getValue()).isEqualTo(body);
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("body")
                            .singleResult()
                            .getValue())
                    .isEqualTo(body);
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "key"))
                    .as("a short text stays a plain string variable")
                    .isEqualTo("k1");
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        KafkaConnectorPlugin plugin = EngineSupport.plugin();

        assertThatThrownBy(() -> plugin.setStringVariableLimit(limit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
        assertThat(plugin.getStringVariableLimit())
                .as("the setting is unchanged")
                .isEqualTo(2000);
        plugin.close();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void aConsumerIsNotCreatedWithALimitOutsideOneTo4000(int limit) {
        InboundSubscription skipping = InboundSubscription.builder("limit")
                .topics("t")
                .startProcess("wait-task")
                .onPoison(PoisonHandling.SKIP)
                .build();
        org.operaton.bpm.engine.RuntimeService runtime =
                (org.operaton.bpm.engine.RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[] {org.operaton.bpm.engine.RuntimeService.class},
                        (proxy, method, args) -> {
                            throw new UnsupportedOperationException("not part of this test");
                        });
        assertThatThrownBy(() -> KafkaProcessConsumer.create(
                        skipping,
                        java.util.Map.of("bootstrap.servers", "localhost:1"),
                        runtime,
                        limit,
                        null,
                        null,
                        Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void anEngineWithoutAJsonSerializerFailsTheRecordLoudlyAndStartsNothing() {
        KafkaConnectorPlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build("kafka-limit-nospin", plugin, false);
        try {
            RecordHandler handler = new RecordHandler(
                    subscription("t"), engine.getRuntimeService(), 2000, (ProcessEngineConfigurationImpl)
                            engine.getProcessEngineConfiguration());
            InboundRecord longRecord =
                    new InboundRecord("t", 0, 0L, 0L, "k", "y".repeat(2001), List.<MessageHeader>of());

            assertThatThrownBy(() -> handler.handle(longRecord))
                    .isInstanceOf(MappingException.class)
                    .hasMessageContaining("variable 'body' cannot be stored")
                    .hasMessageContaining("Cannot store a text of 2001 characters")
                    .hasMessageContaining("operaton-spin-dataformat-json-jackson");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("wait-task")
                            .count())
                    .as("no process was started with a half-mapped record")
                    .isZero();

            // at the default limit a text up to it needs no serializer
            handler.handle(new InboundRecord("t", 0, 1L, 0L, "k", "z".repeat(2000), List.<MessageHeader>of()));
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("wait-task")
                    .singleResult();
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "body");
            assertThat(stored).isInstanceOf(StringValue.class);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aHandlerOfTheOldSignatureHasNoEngineConfigurationSoALongTextIsPoisonEvenWithSpin() {
        KafkaConnectorPlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build("kafka-limit-oldsignature", plugin, true);
        try {
            RecordHandler handler = new RecordHandler(subscription("t"), engine.getRuntimeService());
            InboundRecord longRecord =
                    new InboundRecord("t", 0, 0L, 0L, "k", "y".repeat(2001), List.<MessageHeader>of());

            assertThatThrownBy(() -> handler.handle(longRecord))
                    .isInstanceOf(MappingException.class)
                    .hasMessageContaining("variable 'body' cannot be stored")
                    .hasMessageContaining("a text of 2001 characters")
                    .hasMessageContaining("no process engine configuration is active");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("wait-task")
                            .count())
                    .as("no process was started with a half-mapped record")
                    .isZero();

            // at the default limit a text up to it needs no serializer
            handler.handle(new InboundRecord("t", 0, 1L, 0L, "k", "z".repeat(2000), List.<MessageHeader>of()));
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("wait-task")
                    .singleResult();
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "body");
            assertThat(stored).isInstanceOf(StringValue.class);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void withoutAJsonSerializerALongRecordIsPoisonAtOnceWithTheReasonAndAShortOneRuns() {
        String topic = KafkaBroker.topic("limit-poison");
        String dlt = KafkaBroker.topic("limit-poison-dlt");
        KafkaConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .topics(topic)
                .startProcess("wait-task")
                .variable("body", "value")
                .deadLetterTopic(dlt)
                .retryBackoff(Duration.ofMillis(200))
                .build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("kafka-limit-poison", plugin, false);
        try {
            KafkaBroker.send(topic, "k1", "b".repeat(2001));
            KafkaBroker.send(topic, "k2", "b".repeat(2000));

            var dead = KafkaBroker.read(dlt, Duration.ofSeconds(20));
            assertThat(dead).hasSize(1);
            assertThat(new String(
                            dead.get(0)
                                    .headers()
                                    .lastHeader(KafkaProcessConsumer.DLT_REASON)
                                    .value(),
                            java.nio.charset.StandardCharsets.UTF_8))
                    .contains("variable 'body' cannot be stored")
                    .contains("a text of 2001 characters")
                    .contains("operaton-spin-dataformat-json-jackson");
            await().atMost(Duration.ofSeconds(60))
                    .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .processDefinitionKey("wait-task")
                                    .count())
                            .isEqualTo(1));
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("wait-task")
                    .singleResult();
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "body");
            assertThat(stored).isInstanceOf(StringValue.class);
            assertThat(stored.getValue()).isEqualTo("b".repeat(2000));
        } finally {
            plugin.close();
            engine.close();
        }
    }

    private List<String> startWarnings(boolean spin) {
        String topic = KafkaBroker.topic("limit-warn");
        KafkaConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .topics(topic)
                .startProcess("wait-task")
                .variable("body", "value")
                .build()));
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(KafkaConnectorPlugin.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("kafka-limit-warn-" + spin, plugin, spin);
        try {
            return appender.list.stream()
                    .filter(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .toList();
        } finally {
            logger.detachAppender(appender);
            plugin.close();
            engine.close();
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
                        .contains("poison, dead-lettered (on-poison dead-letter) or skipped (on-poison skip)")
                        .contains("set string-variable-limit to 4000"));
    }

    @Test
    void anEngineWithAJsonSerializerDoesNotWarn() {
        assertThat(startWarnings(true)).noneMatch(message -> message.contains("no JSON serializer"));
    }
}
