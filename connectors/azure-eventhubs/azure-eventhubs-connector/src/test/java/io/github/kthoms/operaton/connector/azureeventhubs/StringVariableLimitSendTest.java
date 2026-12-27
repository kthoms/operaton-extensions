/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport.Received;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * TEST-5 / TEST-9 for the delegate, against the Event Hubs emulator: {@code <resultPrefix>MessageId} is the one text it
 * stores. An id the process supplied is stored as it is. An id the connector generated (a UUID, 36 characters) goes
 * through LongText: over the {@code string-variable-limit} it is a JSON object value that reads back as the same
 * string, and without a JSON serializer a send whose generated id does not fit is refused before anything is sent.
 * Mirrors the Service Bus connector's {@code StringVariableLimitSendTest}.
 */
class StringVariableLimitSendTest {

    private AzureEventHubsConnectorPlugin plugin;
    private ProcessEngine engine;

    private void start(boolean spin, Integer limit) {
        plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = "eventhubs-limit-" + System.nanoTime();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/eventhubs-send-delegate.bpmn")
                .deploy();
    }

    @AfterEach
    void shutDown() {
        if (engine != null) {
            engine.close();
        }
        if (plugin != null) {
            plugin.close();
        }
    }

    private static String token() {
        return "lim-" + UUID.randomUUID();
    }

    private ProcessInstance send(String token, Object messageId) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send-delegate",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("message", "limit-" + token)
                                .putValue("messageId", messageId));
    }

    private TypedValue stored(ProcessInstance instance) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("eventHubsMessageId")
                .singleResult()
                .getTypedValue();
    }

    private static Received sent(String token) {
        return EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1).get(0);
    }

    private static void assertNothingSent(String token) {
        assertThat(EmulatorSupport.read(EmulatorSupport.OUT, token, Duration.ofSeconds(5)))
                .as("Event Hubs saw no event")
                .isEmpty();
    }

    /** An id the process supplied is its own input handed back: a string at any length, whatever the limit. */
    @ParameterizedTest(name = "a supplied message id of {0} characters with the limit 10")
    @ValueSource(ints = {9, 10, 11, 128})
    void aSuppliedMessageIdIsStoredUnconverted(int length) {
        start(true, 10);
        String token = token();
        String id = "i".repeat(length);

        ProcessInstance instance = send(token, id);

        assertThat(sent(token).data().getMessageId()).isEqualTo(id);
        TypedValue value = stored(instance);
        assertThat(value).isInstanceOf(StringValue.class);
        assertThat(value.getValue()).isEqualTo(id);
    }

    @Test
    void aGeneratedMessageIdOverTheLimitIsAJsonObjectValueThatReadsBackTheSame() {
        start(true, 10);
        String token = token();

        ProcessInstance instance = send(token, null);

        String messageId = sent(token).data().getMessageId();
        assertThat(messageId).hasSize(36);
        TypedValue value = stored(instance);
        assertThat(value).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(value.getValue()).isEqualTo(messageId);
    }

    @Test
    void withoutAJsonSerializerASendWhoseGeneratedMessageIdDoesNotFitIsRefusedBeforeAnythingIsSent() {
        start(false, 10);
        String token = token();

        assertThatThrownBy(() -> send(token, null))
                .hasStackTraceContaining("Refused the Azure Event Hubs operation 'eventhubs-send' before the call")
                .hasStackTraceContaining("the message id has 36 characters and the string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertNothingSent(token);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the refused send leaves no process instance")
                .isZero();
    }

    @Test
    void withoutAJsonSerializerASuppliedMessageIdLongerThanTheLimitIsSentAndStoredAsAString() {
        start(false, 10);
        String token = token();

        ProcessInstance instance = send(token, "j".repeat(11));

        assertThat(sent(token).data().getMessageId()).isEqualTo("j".repeat(11));
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
    }

    @Test
    void withTheDefaultLimitAGeneratedIdNeedsNoJsonSerializer() {
        start(false, null);
        String token = token();

        ProcessInstance instance = send(token, null);

        String messageId = sent(token).data().getMessageId();
        assertThat(messageId).hasSize(36);
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
        assertThat(stored(instance).getValue()).isEqualTo(messageId);
    }

    /** A UUID is 36 characters; without Spin the generated id fits at limit 36 and is refused at 35. */
    @ParameterizedTest(name = "a generated id of 36 characters with the limit {0} and no JSON serializer")
    @ValueSource(ints = {36, 35})
    void theGeneratedIdBoundaryIsTheUuidLength(int limit) {
        start(false, limit);
        String token = token();

        if (limit >= 36) {
            ProcessInstance instance = send(token, null);

            String messageId = sent(token).data().getMessageId();
            assertThat(messageId).hasSize(36);
            assertThat(stored(instance)).isInstanceOf(StringValue.class);
            assertThat(stored(instance).getValue()).isEqualTo(messageId);
        } else {
            assertThatThrownBy(() -> send(token, null))
                    .hasStackTraceContaining("before the call")
                    .hasStackTraceContaining(
                            "the message id has 36 characters and the string-variable-limit is only 35");
            assertNothingSent(token);
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }
}
