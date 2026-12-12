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
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.nats.consumer.NatsProcessConsumer;
import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.nats.client.Dispatcher;
import io.nats.client.Message;
import io.nats.client.impl.Headers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against a real NATS server: the default 2000 (the
 * width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The variables are read back
 * after a user task, so the flush is real. Covers every place the connector writes text: the reply of the request
 * delegate, the stream name of the publish delegate and the variables an inbound subscription maps from a message.
 */
class StringVariableLimitEngineTest {

    private static NatsConnectorPlugin plugin(Integer limit) {
        NatsConnectorPlugin plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, NatsConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/limit-publish.bpmn")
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

    private static final AtomicInteger REQUESTS = new AtomicInteger();

    private static Dispatcher responder(String subject, String answer) {
        Dispatcher dispatcher = NatsTestServer.client().createDispatcher(request -> {
            REQUESTS.incrementAndGet();
            NatsTestServer.client()
                    .publish(request.getReplyTo(), new Headers(), answer.getBytes(StandardCharsets.UTF_8));
        });
        dispatcher.subscribe(subject);
        try {
            NatsTestServer.client().flush(Duration.ofSeconds(2));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return dispatcher;
    }

    private static ProcessInstance request(ProcessEngine engine, String subject) {
        return request(engine, subject, Map.of());
    }

    private static ProcessInstance request(ProcessEngine engine, String subject, Map<String, Object> more) {
        Map<String, Object> variables = new HashMap<>(more);
        variables.put("subject", subject);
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
        String subject = NatsTestServer.unique("limit.reply");
        String reply = "r".repeat(length);
        NatsConnectorPlugin plugin = plugin("raised".equals(limitName) ? 4000 : null);
        ProcessEngine engine = build("nats-limit-reply-" + limitName + "-" + length, plugin, true);
        Dispatcher dispatcher = responder(subject, reply);
        try {
            ProcessInstance instance = request(engine, subject);

            if (string) {
                assertString(engine, instance.getId(), "natsReplyBody", reply);
            } else {
                assertJsonObject(engine, instance.getId(), "natsReplyBody", reply);
            }
        } finally {
            NatsTestServer.client().closeDispatcher(dispatcher);
            engine.close();
            plugin.close();
        }
    }

    @Test
    void theRequestIsRefusedBeforeTheSendWhenTheReplyMayNotFitAndTheEngineHasNoJsonSerializer() {
        String subject = NatsTestServer.unique("limit.reply.nospin");
        NatsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("nats-limit-reply-nospin", plugin, false);
        Dispatcher dispatcher = responder(subject, "x".repeat(2001));
        int before = REQUESTS.get();
        try {
            assertThatThrownBy(() -> request(engine, subject))
                    .hasStackTraceContaining("Refused the NATS operation 'nats-request' before the call")
                    .hasStackTraceContaining("maxReplyBytes")
                    .hasStackTraceContaining("replyFormat to BYTES")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(REQUESTS.get()).as("the responder saw no request").isEqualTo(before);
        } finally {
            NatsTestServer.client().closeDispatcher(dispatcher);
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aRequestWhoseReplyCannotExceedTheLimitOrIsBytesRunsWithoutSpin() {
        String subject = NatsTestServer.unique("limit.reply.nospin.ok");
        NatsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("nats-limit-reply-nospin-ok", plugin, false);
        Dispatcher dispatcher = responder(subject, "x".repeat(2000));
        try {
            ProcessInstance bounded = request(engine, subject, Map.of("maxReplyBytes", 2000));
            assertString(engine, bounded.getId(), "natsReplyBody", "x".repeat(2000));

            ProcessInstance bytes = request(engine, subject, Map.of("replyFormat", "BYTES"));
            assertThat(engine.getRuntimeService().getVariable(bytes.getId(), "natsReplyBody"))
                    .isEqualTo("x".repeat(2000).getBytes(StandardCharsets.UTF_8));
        } finally {
            NatsTestServer.client().closeDispatcher(dispatcher);
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aReplyLargerThanMaxReplyBytesFailsLoudly() {
        String subject = NatsTestServer.unique("limit.reply.toolong");
        NatsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("nats-limit-reply-toolong", plugin, true);
        Dispatcher dispatcher = responder(subject, "x".repeat(2001));
        try {
            assertThatThrownBy(() -> request(engine, subject, Map.of("maxReplyBytes", 2000)))
                    .hasStackTraceContaining("more than the limit of 2000 bytes (maxReplyBytes)");
        } finally {
            NatsTestServer.client().closeDispatcher(dispatcher);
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
        NatsConnectorPlugin plugin = plugin(limit);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            plugin.close();
        }
    }

    private static ProcessInstance publish(ProcessEngine engine, String stream, String subject) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("subject", subject);
        variables.put("body", "event");
        variables.put("jetStream", true);
        variables.put("stream", stream);
        variables.put("deliveryMode", "IMMEDIATE");
        return engine.getRuntimeService().startProcessInstanceByKey("limit-publish", variables);
    }

    @Test
    void aStreamNameOverTheLimitIsAJsonObjectValueWhenTheEngineCanStoreOne() {
        String subject = "limit." + NatsTestServer.unique("pub");
        String stream = NatsTestServer.createStream("limit-stream", subject);
        NatsConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("nats-limit-stream", plugin, true);
        try {
            ProcessInstance instance = publish(engine, stream, subject);

            assertJsonObject(engine, instance.getId(), "natsStream", stream);
            assertThat(NatsTestServer.messages(stream)).isEqualTo(1);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aJetStreamPublishThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String subject = "limit." + NatsTestServer.unique("pub");
        String stream = NatsTestServer.createStream("limit-stream", subject);
        NatsConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("nats-limit-stream-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> publish(engine, stream, subject))
                    .hasStackTraceContaining("Refused the NATS operation 'nats-publish' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 1")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(NatsTestServer.messages(stream))
                    .as("nothing was published: a retry cannot repeat it")
                    .isZero();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aPublishRunsWithoutSpinAtTheDefaultLimitBecauseTheStreamNameIsShort() {
        String subject = "limit." + NatsTestServer.unique("pub");
        String stream = NatsTestServer.createStream("limit-stream", subject);
        NatsConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("nats-limit-stream-default-nospin", plugin, false);
        try {
            ProcessInstance instance = publish(engine, stream, subject);

            assertString(engine, instance.getId(), "natsStream", stream);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    record Setup(String stream, String subject, String durable, String dlqStream, String dlqSubject) {}

    private static Setup setup() {
        String id = NatsTestServer.unique("t");
        String subject = "limit." + id;
        String dlq = "dlq.limit." + id;
        return new Setup(
                NatsTestServer.createStream("limit", subject),
                subject,
                "engine-" + id,
                NatsTestServer.createStream("dlq", dlq),
                dlq);
    }

    private static NatsSubscription.Builder subscription(Setup s) {
        return NatsSubscription.builder("sub-" + s.durable()).stream(s.stream())
                .durable(s.durable())
                .filterSubject(s.subject())
                .deadLetterSubject(s.dlqSubject())
                .ackWait(Duration.ofSeconds(5))
                .startProcess("wait-task")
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
        Setup s = setup();
        String body = "b".repeat(length);
        NatsConnectorPlugin plugin = plugin("raised".equals(limitName) ? 4000 : null);
        plugin.setSubscriptions(List.of(subscription(s).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("nats-limit-in-" + limitName + "-" + length, plugin, true);
        try {
            NatsTestServer.publish(s.subject(), body);

            awaitInstances(engine, 1);
            if (string) {
                assertString(engine, onlyInstance(engine), "text", body);
            } else {
                assertJsonObject(engine, onlyInstance(engine), "text", body);
            }
            assertThat(NatsTestServer.messages(s.dlqStream()))
                    .as("the message is never dead-lettered for its length")
                    .isZero();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void anInboundJsonFieldOverTheLimitIsAJsonObjectValueToo() {
        Setup s = setup();
        String field = "f".repeat(2500);
        NatsConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(
                List.of(subscription(s).variable("note", "$.note").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("nats-limit-in-json", plugin, true);
        try {
            NatsTestServer.publish(s.subject(), "{\"note\":\"" + field + "\"}");

            awaitInstances(engine, 1);
            assertJsonObject(engine, onlyInstance(engine), "note", field);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void withoutAJsonSerializerALongInboundBodyIsDeadLetteredWithTheReasonAndAShortOneRuns() {
        Setup s = setup();
        NatsConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(List.of(subscription(s).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("nats-limit-in-nospin", plugin, false);
        try {
            NatsTestServer.publish(s.subject(), "b".repeat(2001));
            NatsTestServer.publish(s.subject(), "b".repeat(2000));

            List<Message> dead = NatsTestServer.read(s.dlqStream(), s.dlqSubject(), Duration.ofSeconds(10));
            assertThat(dead).hasSize(1);
            assertThat(dead.get(0).getHeaders().getFirst(NatsProcessConsumer.DLT_REASON))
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
        Setup s = setup();
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(NatsConnectorPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        NatsConnectorPlugin plugin = plugin(null);
        plugin.setSubscriptions(List.of(subscription(s).variable("text", "body").build()));
        plugin.setAutoStartConsumers(true);
        ProcessEngine engine = build("nats-limit-warn-" + spin, plugin, spin);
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
