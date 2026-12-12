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
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.jms.ArtemisBroker.Received;
import io.github.kthoms.operaton.connector.jms.consumer.JmsProcessConsumer;
import io.github.kthoms.operaton.connector.jms.consumer.JmsSubscription;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real broker: the default 2000 (the width
 * of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The variables are read back after a
 * user task, so the flush is real. Covers both places the connector writes text: the reply of the request delegate
 * and the variables an inbound subscription maps from a message.
 */
class StringVariableLimitEngineTest {

    private static JmsConnectorPlugin plugin(Integer limit) {
        JmsConnectorPlugin plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, JmsConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/limit-request.bpmn")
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

    private static ProcessInstance request(ProcessEngine engine, String queue, Map<String, Object> more) {
        Map<String, Object> variables = new java.util.HashMap<>(more);
        variables.put("destination", queue);
        variables.put("body", "ping");
        variables.put("timeoutMs", 10_000);
        return engine.getRuntimeService().startProcessInstanceByKey("limit-request", variables);
    }

    @ParameterizedTest(name = "{0}: a reply of {1} characters is a string: {2}")
    @CsvSource({
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void aReplyUpToTheLimitIsAStringAndALongerOneAJsonObjectValue(String limitName, int length, boolean string) {
        String queue = ArtemisBroker.unique("limit-reply");
        String reply = "r".repeat(length);
        JmsConnectorPlugin plugin = plugin("raised".equals(limitName) ? 4000 : null);
        ProcessEngine engine = build("jms-limit-reply-" + limitName + "-" + length, plugin, true);
        try (Responder responder = new Responder(queue, question -> reply)) {
            ProcessInstance instance = request(engine, queue, Map.of());

            if (string) {
                assertString(engine, instance.getId(), "jmsReplyBody", reply);
            } else {
                assertJsonObject(engine, instance.getId(), "jmsReplyBody", reply);
            }
        } finally {
            engine.close();
            plugin.close();
        }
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
        JmsConnectorPlugin plugin = plugin(limit);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            plugin.close();
        }
    }

    @Test
    void theRequestIsRefusedBeforeTheSendWhenTheReplyMayNotFitAndTheEngineHasNoJsonSerializer() {
        String queue = ArtemisBroker.unique("limit-nospin");
        JmsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("jms-limit-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> request(engine, queue, Map.of()))
                    .hasStackTraceContaining("Refused the JMS operation 'jms-request' before the call")
                    .hasStackTraceContaining("maxReplyBytes")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(ArtemisBroker.ready(queue))
                    .as("nothing was sent: a retry cannot repeat the request")
                    .isZero();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aRequestWhoseReplyCannotExceedTheLimitRunsWithoutSpin() {
        String queue = ArtemisBroker.unique("limit-nospin-ok");
        JmsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("jms-limit-nospin-ok", plugin, false);
        try (Responder responder = new Responder(queue, question -> "x".repeat(2000))) {
            ProcessInstance instance = request(engine, queue, Map.of("maxReplyBytes", 2000));

            assertString(engine, instance.getId(), "jmsReplyBody", "x".repeat(2000));
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aReplyLongerThanMaxReplyBytesStillFailsLoudly() {
        String queue = ArtemisBroker.unique("limit-too-long");
        JmsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("jms-limit-too-long", plugin, false);
        try (Responder responder = new Responder(queue, question -> "x".repeat(2001))) {
            assertThatThrownBy(() -> request(engine, queue, Map.of("maxReplyBytes", 2000)))
                    .hasStackTraceContaining("more than the limit of 2000 bytes (maxReplyBytes)");
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private static JmsSubscription.Builder subscription(String queue, String dlq) {
        return JmsSubscription.builder("limit")
                .queue(queue)
                .startProcess("wait-task")
                .variable("text", "body")
                .deadLetterQueue(dlq)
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

    @ParameterizedTest(name = "{0}: a message body of {1} characters is a string: {2}")
    @CsvSource({
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void anInboundBodyUpToTheLimitIsAStringAndALongerOneAJsonObjectValueAndIsNeverRefused(
            String limitName, int length, boolean string) {
        String queue = ArtemisBroker.unique("limit-in");
        String dlq = ArtemisBroker.unique("limit-in-dlq");
        String body = "b".repeat(length);
        JmsConnectorPlugin plugin = plugin("raised".equals(limitName) ? 4000 : null);
        plugin.setSubscriptions(List.of(subscription(queue, dlq).build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("jms-limit-in-" + limitName + "-" + length, plugin, true);
        try {
            ArtemisBroker.send(queue, body);

            awaitInstances(engine, 1);
            String id = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .singleResult()
                    .getId();
            if (string) {
                assertString(engine, id, "text", body);
            } else {
                assertJsonObject(engine, id, "text", body);
            }
            assertThat(ArtemisBroker.read(dlq, Duration.ofMillis(300)))
                    .as("the message is never dead-lettered for its length")
                    .isEmpty();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anInboundJsonFieldOverTheLimitIsAJsonObjectValueToo() {
        String queue = ArtemisBroker.unique("limit-in-json");
        String dlq = ArtemisBroker.unique("limit-in-json-dlq");
        String field = "f".repeat(2500);
        JmsConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(List.of(JmsSubscription.builder("limit-json")
                .queue(queue)
                .startProcess("wait-task")
                .variable("note", "$.note")
                .deadLetterQueue(dlq)
                .build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("jms-limit-in-json", plugin, true);
        try {
            ArtemisBroker.send(queue, "{\"note\":\"" + field + "\"}");

            awaitInstances(engine, 1);
            assertJsonObject(
                    engine,
                    engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .singleResult()
                            .getId(),
                    "note",
                    field);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void withoutAJsonSerializerALongInboundBodyIsDeadLetteredWithTheReasonAndAShortOneRuns() {
        String queue = ArtemisBroker.unique("limit-in-nospin");
        String dlq = ArtemisBroker.unique("limit-in-nospin-dlq");
        JmsConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(List.of(subscription(queue, dlq).build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("jms-limit-in-nospin", plugin, false);
        try {
            ArtemisBroker.send(queue, "b".repeat(2001));
            ArtemisBroker.send(queue, "b".repeat(2000));

            List<Received> dead = ArtemisBroker.read(dlq, Duration.ofSeconds(10));
            assertThat(dead).hasSize(1);
            assertThat(dead.get(0).property(JmsProcessConsumer.DLT_REASON))
                    .contains("variable 'text' cannot be stored")
                    .contains("a text of 2001 characters")
                    .contains("operaton-spin-dataformat-json-jackson");
            awaitInstances(engine, 1);
            assertString(
                    engine,
                    engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .singleResult()
                            .getId(),
                    "text",
                    "b".repeat(2000));
        } finally {
            engine.close();
            plugin.close();
        }
    }

    private List<String> startWarnings(boolean spin) {
        String queue = ArtemisBroker.unique("limit-warn");
        String dlq = queue + "-dlq";
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(JmsConnectorPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        JmsConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(queue, dlq).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("jms-limit-warn-" + spin, plugin, spin);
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
