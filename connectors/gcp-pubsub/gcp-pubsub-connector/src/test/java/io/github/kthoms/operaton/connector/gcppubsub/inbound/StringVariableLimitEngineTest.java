/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.gcppubsub.EmulatorSupport;
import io.github.kthoms.operaton.connector.gcppubsub.EngineSupport;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) fed by a real Pub/Sub emulator: the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A mapped text up to the limit is a string
 * variable, one character more is a JSON object value that reads back as the same text (the user task makes the
 * engine flush, and the variable is read from the database); a limit outside 1 to 4000 is refused; an engine without a
 * JSON serializer fails the message loudly and starts nothing.
 */
class StringVariableLimitEngineTest {

    private static ProcessEngine build(String name, GcpPubSubConnectorPlugin plugin, boolean spin) {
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

    private static InboundMessage message(String body) {
        return new InboundMessage("projects/p/subscriptions/sub", "id-1", body, Map.of(), null, Instant.now());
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
        String body = "x".repeat(length);
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        String topic = EmulatorSupport.createTopic("limit");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-sub", false);
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .subscription(subscription)
                .startProcess("wait-task")
                .variable("body", "body")
                .variable("short", "messageId")
                .build()));
        if ("raised".equals(limit)) {
            plugin.setStringVariableLimit(4000);
        }
        ProcessEngine engine = build("gcp-limit-" + limit + "-" + length, plugin, true);
        try {
            EmulatorSupport.publish(topic, body);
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
            TypedValue shortText = engine.getRuntimeService().getVariableTyped(instance.getId(), "short");
            assertThat(shortText)
                    .as("a short text stays a plain string variable")
                    .isInstanceOf(StringValue.class);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();

        assertThatThrownBy(() -> plugin.setStringVariableLimit(limit))
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
        assertThat(plugin.getStringVariableLimit())
                .as("the setting is unchanged")
                .isEqualTo(2000);
        plugin.close();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void aHandlerIsNotCreatedWithALimitOutsideOneTo4000(int limit) {
        InboundSubscription subscription = InboundSubscription.builder("limit")
                .subscription("sub")
                .startProcess("wait-task")
                .build();
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        try {
            RuntimeService runtime = (RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                        throw new UnsupportedOperationException("not part of this test");
                    });
            assertThatThrownBy(() -> PubSubProcessConsumer.create(
                            subscription,
                            plugin.getRegistry().connection("gcp"),
                            runtime,
                            limit,
                            null,
                            Duration.ofSeconds(1)))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        } finally {
            plugin.close();
        }
    }

    @Test
    void anEngineWithoutAJsonSerializerFailsTheMessageLoudlyAndStartsNothing() {
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build("gcp-limit-nospin", plugin, false);
        try {
            MessageHandler handler = new MessageHandler(
                    InboundSubscription.builder("limit")
                            .subscription("sub")
                            .startProcess("wait-task")
                            .variable("body", "body")
                            .build(),
                    engine.getRuntimeService(),
                    2000,
                    (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());

            assertThatThrownBy(() -> handler.handle(message("y".repeat(2001))))
                    .isInstanceOf(MappingException.class)
                    .hasMessageContaining("variable 'body' cannot be stored")
                    .hasMessageContaining("Cannot store a text of 2001 characters")
                    .hasMessageContaining("operaton-spin-dataformat-json-jackson");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("wait-task")
                            .count())
                    .as("no process was started with a half-mapped message")
                    .isZero();

            // at the default limit a text up to it needs no serializer
            handler.handle(message("z".repeat(2000)));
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
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build("gcp-limit-oldsignature", plugin, true);
        try {
            MessageHandler handler = new MessageHandler(
                    InboundSubscription.builder("limit")
                            .subscription("sub")
                            .startProcess("wait-task")
                            .variable("body", "body")
                            .build(),
                    engine.getRuntimeService());

            assertThatThrownBy(() -> handler.handle(message("y".repeat(2001))))
                    .isInstanceOf(MappingException.class)
                    .hasMessageContaining("variable 'body' cannot be stored")
                    .hasMessageContaining("a text of 2001 characters")
                    .hasMessageContaining("no process engine configuration is active");
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("wait-task")
                            .count())
                    .as("no process was started with a half-mapped message")
                    .isZero();

            // at the default limit a text up to it needs no serializer
            handler.handle(message("z".repeat(2000)));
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
    void withoutAJsonSerializerALongMessageIsPoisonAtOnceWithTheReasonAndAShortOneRuns() {
        String topic = EmulatorSupport.createTopic("limit-poison");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-poison-sub", false);
        String dlqTopic = EmulatorSupport.createTopic("limit-poison-dlq");
        String dlqSubscription = EmulatorSupport.createSubscription(dlqTopic, "limit-poison-dlq-sub", false);
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .subscription(subscription)
                .startProcess("wait-task")
                .variable("body", "body")
                .deadLetterTopic(dlqTopic)
                .build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("gcp-limit-poison", plugin, false);
        try {
            EmulatorSupport.publish(topic, "b".repeat(2001));
            EmulatorSupport.publish(topic, "b".repeat(2000));

            var dead = EmulatorSupport.pull(dlqSubscription, 1, Duration.ofSeconds(30));
            assertThat(dead).hasSize(1);
            assertThat(dead.get(0).getAttributesMap().get(PubSubProcessConsumer.DLQ_REASON))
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
        String topic = EmulatorSupport.createTopic("limit-warn");
        String subscription = EmulatorSupport.createSubscription(topic, "limit-warn-sub", false);
        GcpPubSubConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .subscription(subscription)
                .startProcess("wait-task")
                .variable("body", "body")
                .build()));
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GcpPubSubConnectorPlugin.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("gcp-limit-warn-" + spin, plugin, spin);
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
                        .contains(
                                "poison, published to the dead-letter topic (on-poison dead-letter) or dropped (on-poison drop)")
                        .contains("set string-variable-limit to 4000"));
    }

    @Test
    void anEngineWithAJsonSerializerDoesNotWarn() {
        assertThat(startWarnings(true)).noneMatch(message -> message.contains("no JSON serializer"));
    }
}
