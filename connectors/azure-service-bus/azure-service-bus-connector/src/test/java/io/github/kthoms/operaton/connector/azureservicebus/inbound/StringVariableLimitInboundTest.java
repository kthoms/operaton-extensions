/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;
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
 * CFG-9 for the inbound side, through a real embedded engine (H2, with and without Spin JSON): a mapped text of exactly
 * {@code string-variable-limit} characters is a string variable, one more a JSON object value that reads back as the
 * same string; an engine without a JSON serializer makes such a message poison with the reason, and starts nothing.
 * A correlation value over the limit stays poison (no stored variable can equal it).
 */
class StringVariableLimitInboundTest {

    private ProcessEngine engine;

    private ProcessEngineConfigurationImpl build(boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = "azure-inbound-limit-" + System.nanoTime();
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
                .addClasspathResource("bpmn/wait-task.bpmn")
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

    private static InboundMessage message(String body) {
        return new InboundMessage("q", "m-1", body, Map.of(), null, null, null, null, Instant.EPOCH, 0);
    }

    private static InboundSubscription start() {
        return InboundSubscription.builder("limit")
                .queue("q")
                .startProcess("wait-task")
                .bodyFormat(BodyFormat.TEXT)
                .variable("note", "body")
                .variable("short", "const:ok")
                .build();
    }

    private TypedValue typed(String instanceId, String variable) {
        return engine.getRuntimeService().getVariableTyped(instanceId, variable);
    }

    private ProcessInstance only(String key) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(key)
                .singleResult();
    }

    @ParameterizedTest(name = "limit {0}: {1} characters stored as a string: {2}")
    @CsvSource({
        "10, 9, true",
        "10, 10, true",
        "10, 11, false",
        "10, 500, false",
        "2000, 2000, true",
        "2000, 2001, false",
        "4000, 4000, true",
        "4000, 4001, false"
    })
    void aMappedTextUpToTheLimitIsAStringAndLongerTextAJsonObjectValueThatReadsBackTheSame(
            int limit, int length, boolean string) {
        ProcessEngineConfigurationImpl configuration = build(true);
        String body = "x".repeat(length);

        new MessageHandler(start(), engine.getRuntimeService(), limit, configuration).handle(message(body));

        ProcessInstance instance = only("wait-task");
        TypedValue stored = typed(instance.getId(), "note");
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
                        .variableName("note")
                        .singleResult()
                        .getValue())
                .isEqualTo(body);
        assertThat(typed(instance.getId(), "short"))
                .as("a short text stays a plain string variable")
                .isInstanceOf(StringValue.class);
    }

    @Test
    void withoutAJsonSerializerATextOverTheLimitIsPoisonWithTheReasonAndStartsNothing() {
        ProcessEngineConfigurationImpl configuration = build(false);
        MessageHandler handler = new MessageHandler(start(), engine.getRuntimeService(), 10, configuration);

        assertThatThrownBy(() -> handler.handle(message("y".repeat(11))))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("variable 'note' cannot be stored")
                .hasMessageContaining("a text of 11 characters (more than 10, the string-variable-limit)")
                .hasMessageContaining("operaton-spin-dataformat-json-jackson")
                .hasMessageNotContaining("yyyyyyyyyy");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("wait-task")
                        .count())
                .as("no process was started with a half-mapped message")
                .isZero();

        // a text up to the limit needs no serializer
        handler.handle(message("z".repeat(10)));
        assertThat(typed(only("wait-task").getId(), "note")).isInstanceOf(StringValue.class);
    }

    @Test
    void aHandlerWithoutAnEngineConfigurationTreatsALongTextAsPoison() {
        build(true);
        MessageHandler handler = new MessageHandler(start(), engine.getRuntimeService());

        assertThatThrownBy(() -> handler.handle(message("y".repeat(2001))))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("variable 'note' cannot be stored")
                .hasMessageContaining("no process engine configuration is active");

        handler.handle(message("z".repeat(2000)));
        assertThat(typed(only("wait-task").getId(), "note")).isInstanceOf(StringValue.class);
    }

    @Test
    void aCorrelationValueOverTheLimitIsPoisonEvenWithAJsonSerializer() {
        ProcessEngineConfigurationImpl configuration = build(true);
        InboundSubscription correlate = InboundSubscription.builder("limit-correlate")
                .queue("q")
                .correlateMessage("payment-received")
                .bodyFormat(BodyFormat.TEXT)
                .correlationKey("ref", "body")
                .build();
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "o-1", Map.of("ref", "r".repeat(10)));
        MessageHandler handler = new MessageHandler(correlate, engine.getRuntimeService(), 10, configuration);

        assertThatThrownBy(() -> handler.handle(message("r".repeat(11))))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining(
                        "correlation key 'ref' has 11 characters, the limit is 10 (string-variable-limit)");

        handler.handle(message("r".repeat(10)));
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .as("the matching message was correlated and the instance ended")
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aHandlerIsNotCreatedWithALimitOutsideOneTo4000(int limit) {
        ProcessEngineConfigurationImpl configuration = build(true);

        assertThatThrownBy(() -> new MessageHandler(start(), engine.getRuntimeService(), limit, configuration))
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }
}
