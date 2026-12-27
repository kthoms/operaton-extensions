/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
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
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * TEST-5 / TEST-9, the long-text path of the inbound side (README "Long texts and the string-variable-limit"), through
 * the consumer's round and a real embedded engine (H2, with and without Spin JSON): a mapped text of exactly {@code
 * string-variable-limit} characters is a string variable, one more a JSON object value that reads back as the same
 * string (runtime and history); without a JSON serializer such an event is poison and starts nothing. Mirrors the
 * Service Bus connector's {@code StringVariableLimitInboundTest}.
 */
class StringVariableLimitInboundTest {

    private ProcessEngine engine;

    private ProcessEngineConfigurationImpl build(boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = "eventhubs-inbound-limit-" + System.nanoTime();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        configuration.setProcessEnginePlugins(plugins);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/recording-start.bpmn")
                .addClasspathResource("bpmn/wait-message.bpmn")
                .deploy();
        return configuration;
    }

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
        }
    }

    /** A JSON body of exactly {@code length} characters (at least 8). */
    private static String jsonOfLength(int length) {
        return "{\"p\":\"" + "x".repeat(length - 8) + "\"}";
    }

    private static InboundMessage event(long sequence, String body) {
        return new InboundMessage(
                "hub",
                "$Default",
                "0",
                sequence,
                String.valueOf(sequence),
                body,
                body.length(),
                Map.of(),
                null,
                null,
                null,
                null,
                Instant.EPOCH);
    }

    /** The default mapping: no {@code variables}, so the whole body is the variable {@code payload}. */
    private static InboundSubscription.Builder defaultPayload() {
        return InboundSubscription.builder("lim")
                .eventHub("hub")
                .startProcess("start-route")
                .onFailure(FailureHandling.SKIP)
                .retryBackoff(Duration.ofMillis(10))
                .maxRetryBackoff(Duration.ofMillis(10));
    }

    private EventHubsProcessConsumer consumer(
            InboundSubscription subscription, int limit, ProcessEngineConfigurationImpl configuration) {
        MessageHandler handler = new MessageHandler(
                subscription, engine.getRuntimeService(), engine.getHistoryService(), limit, configuration);
        return EventHubsProcessConsumer.create(subscription, null, handler, Duration.ofSeconds(5));
    }

    private ProcessInstance only() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("start-route")
                .singleResult();
    }

    private long instances() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("start-route")
                .count();
    }

    @ParameterizedTest(name = "limit {0}: a payload of {1} characters is a string: {2}")
    @CsvSource({
        "2000, 1999, true",
        "2000, 2000, true",
        "2000, 2001, false",
        "2000, 4000, false",
        "4000, 4000, true",
        "4000, 4001, false",
        "10, 10, true",
        "10, 11, false"
    })
    void theDefaultPayloadUpToTheLimitIsAStringAndLongerAJsonObjectValueThatReadsBackTheSame(
            int limit, int length, boolean string) {
        ProcessEngineConfigurationImpl configuration = build(true);
        // the event id is a plain string variable: with the limit 10 no id fits, so that row runs without deduplication
        InboundSubscription subscription =
                defaultPayload().deduplicate(limit >= 100).build();
        EventHubsProcessConsumer consumer = consumer(subscription, limit, configuration);
        String body = jsonOfLength(length);
        assertThat(body).hasSize(length);

        consumer.handleBatch(List.of(event(1, body)), () -> {});

        assertThat(consumer.handledCount()).isEqualTo(1);
        assertThat(consumer.errorCount()).isZero();
        ProcessInstance instance = only();
        TypedValue stored = engine.getRuntimeService().<TypedValue>getVariableTyped(instance.getId(), "payload");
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
                        .variableName("payload")
                        .singleResult()
                        .getValue())
                .isEqualTo(body);
        if (subscription.deduplicate()) {
            assertThat(engine.getRuntimeService()
                            .<TypedValue>getVariableTyped(instance.getId(), InboundSubscription.EVENT_ID_VARIABLE))
                    .as("the event id stays a plain string variable, so the duplicate check can query it")
                    .isInstanceOf(StringValue.class);
        }
    }

    @Test
    void aMappedVariableOverTheLimitIsAJsonObjectValueAndAShortOneStaysAString() {
        ProcessEngineConfigurationImpl configuration = build(true);
        InboundSubscription subscription = InboundSubscription.builder("lim")
                .eventHub("hub")
                .startProcess("start-route")
                .deduplicate(false)
                .variable("note", "$.p")
                .variable("short", "const:ok")
                .build();
        String note = "n".repeat(11);

        consumer(subscription, 10, configuration).handleBatch(List.of(event(1, "{\"p\":\"" + note + "\"}")), () -> {});

        ProcessInstance instance = only();
        TypedValue stored = engine.getRuntimeService().<TypedValue>getVariableTyped(instance.getId(), "note");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo(note);
        assertThat(engine.getRuntimeService().<TypedValue>getVariableTyped(instance.getId(), "short"))
                .isInstanceOf(StringValue.class);
    }

    @Test
    void withoutAJsonSerializerAPayloadOverTheLimitIsPoisonAndStartsNothingWhileOneAtTheLimitStarts() {
        ProcessEngineConfigurationImpl configuration = build(false);
        EventHubsProcessConsumer consumer = consumer(defaultPayload().build(), 2000, configuration);

        consumer.handleBatch(List.of(event(1, jsonOfLength(2001))), () -> {});

        assertThat(consumer.skippedCount())
                .as("poison is skipped at once under SKIP")
                .isEqualTo(1);
        assertThat(consumer.lastError())
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("variable 'payload' cannot be stored")
                .hasMessageContaining("operaton-spin-dataformat-json-jackson")
                .hasMessageNotContaining("xxxxxxxxxx");
        assertThat(instances())
                .as("no process was started with a half-mapped event")
                .isZero();

        consumer.handleBatch(List.of(event(2, jsonOfLength(2000))), () -> {});

        assertThat(instances()).isEqualTo(1);
        assertThat(engine.getRuntimeService().<TypedValue>getVariableTyped(only().getId(), "payload"))
                .isInstanceOf(StringValue.class);
    }

    @Test
    void aCorrelationValueOverTheLimitIsPoisonEvenWithAJsonSerializer() {
        ProcessEngineConfigurationImpl configuration = build(true);
        InboundSubscription correlate = InboundSubscription.builder("lim-c")
                .eventHub("hub")
                .correlateMessage("alert")
                .bodyFormat(BodyFormat.TEXT)
                .correlationKey("ref", "body")
                .build();
        ProcessInstance waiting =
                engine.getRuntimeService().startProcessInstanceByKey("wait-message", Map.of("ref", "r".repeat(10)));
        MessageHandler handler = new MessageHandler(
                correlate, engine.getRuntimeService(), engine.getHistoryService(), 10, configuration);

        assertThatThrownBy(() -> handler.handle(event(1, "r".repeat(11))))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining(
                        "correlation key 'ref' has 11 characters, the limit is 10 (string-variable-limit)");

        handler.handle(event(2, "r".repeat(10)));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(waiting.getId())
                        .taskDefinitionKey("after")
                        .count())
                .as("the matching event was correlated")
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aHandlerIsNotCreatedWithALimitOutsideOneTo4000(int limit) {
        ProcessEngineConfigurationImpl configuration = build(true);

        assertThatThrownBy(() -> new MessageHandler(
                        defaultPayload().deduplicate(false).build(),
                        engine.getRuntimeService(),
                        engine.getHistoryService(),
                        limit,
                        configuration))
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }
}
