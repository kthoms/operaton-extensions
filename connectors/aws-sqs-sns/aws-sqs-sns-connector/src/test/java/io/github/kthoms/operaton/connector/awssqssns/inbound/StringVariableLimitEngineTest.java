/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsConnectorPlugin;
import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsException;
import io.github.kthoms.operaton.connector.awssqssns.EngineSupport;
import io.github.kthoms.operaton.connector.awssqssns.LocalStackSupport;
import java.time.Duration;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) fed by a real SQS (LocalStack): the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A mapped text up to the limit is a string
 * variable, one character more is a JSON object value that reads back as the same text (the user task makes the
 * engine flush, and the variable is read from the database); a limit outside 1 to 4000 is refused; an engine without a
 * JSON serializer fails the message loudly and starts nothing.
 */
class StringVariableLimitEngineTest {

    private static ProcessEngine build(String name, AwsSqsSnsConnectorPlugin plugin, boolean spin) {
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
        return new InboundMessage("http://localhost/000000000000/q", "m-1", body, Map.of(), Map.of(), null);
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
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        String url = LocalStackSupport.createQueue("limit");
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .queue(url)
                .startProcess("wait-task")
                .variable("body", "body")
                .variable("short", "messageId")
                .waitTime(Duration.ofSeconds(1))
                .retryBackoff(Duration.ofSeconds(1))
                .build()));
        if ("raised".equals(limit)) {
            plugin.setStringVariableLimit(4000);
        }
        ProcessEngine engine = build("sqs-limit-" + limit + "-" + length, plugin, true);
        try {
            LocalStackSupport.sqs().sendMessage(b -> b.queueUrl(url).messageBody(body));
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
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();

        assertThatThrownBy(() -> plugin.setStringVariableLimit(limit))
                .isInstanceOf(AwsSqsSnsException.class)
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
                .queue("q")
                .startProcess("wait-task")
                .build();
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        try {
            RuntimeService runtime = (RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                        throw new UnsupportedOperationException("not part of this test");
                    });
            assertThatThrownBy(() -> SqsProcessConsumer.create(
                            subscription,
                            plugin.getRegistry().connection("aws"),
                            runtime,
                            limit,
                            null,
                            Duration.ofSeconds(1)))
                    .isInstanceOf(AwsSqsSnsException.class)
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        } finally {
            plugin.close();
        }
    }

    @Test
    void anEngineWithoutAJsonSerializerFailsTheMessageLoudlyAndStartsNothing() {
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build("sqs-limit-nospin", plugin, false);
        try {
            MessageHandler handler = new MessageHandler(
                    InboundSubscription.builder("limit")
                            .queue("q")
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
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        ProcessEngine engine = build("sqs-limit-oldsignature", plugin, true);
        try {
            MessageHandler handler = new MessageHandler(
                    InboundSubscription.builder("limit")
                            .queue("q")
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
        String url = LocalStackSupport.createQueue("limit-poison");
        String dlq = LocalStackSupport.createQueue("limit-poison-dlq");
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .queue(url)
                .startProcess("wait-task")
                .variable("body", "body")
                .waitTime(Duration.ofSeconds(1))
                .retryBackoff(Duration.ofSeconds(1))
                .deadLetterQueue(LocalStackSupport.queueName(dlq))
                .build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("sqs-limit-poison", plugin, false);
        try {
            LocalStackSupport.sqs().sendMessage(b -> b.queueUrl(url).messageBody("b".repeat(2001)));
            LocalStackSupport.sqs().sendMessage(b -> b.queueUrl(url).messageBody("b".repeat(2000)));

            var dead = LocalStackSupport.drain(dlq, 1);
            assertThat(dead).hasSize(1);
            assertThat(dead.get(0)
                            .messageAttributes()
                            .get(SqsProcessConsumer.DLQ_REASON)
                            .stringValue())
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
        String url = LocalStackSupport.createQueue("limit-warn");
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .queue(url)
                .startProcess("wait-task")
                .variable("body", "body")
                .waitTime(Duration.ofSeconds(1))
                .build()));
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AwsSqsSnsConnectorPlugin.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("sqs-limit-warn-" + spin, plugin, spin);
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
                                "poison, sent to the dead-letter queue (on-poison dead-letter) or deleted (on-poison delete)")
                        .contains("set string-variable-limit to 4000"));
    }

    @Test
    void anEngineWithAJsonSerializerDoesNotWarn() {
        assertThat(startWarnings(true)).noneMatch(message -> message.contains("no JSON serializer"));
    }
}
