/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
 * CFG-9 for the delegate, against the Service Bus emulator: the message id is the one text it stores. An id the process
 * supplied is stored as it is. An id the connector generated (36 characters) goes through LongText: with a small
 * {@code string-variable-limit} (10) it is a JSON object value that reads back as the same string, and without a JSON
 * serializer a send whose generated id does not fit is refused before anything is sent.
 */
class StringVariableLimitSendTest {

    private AzureServiceBusConnectorPlugin plugin;
    private ProcessEngine engine;

    private void start(boolean spin, Integer limit) {
        plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = "azure-limit-" + System.nanoTime();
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
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/servicebus-send-message-id.bpmn")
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

    private ProcessInstance send(String messageId) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send-message-id",
                        Variables.putValue("payload", "hello").putValue("messageId", messageId));
    }

    private TypedValue stored(ProcessInstance instance) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("serviceBusMessageId")
                .singleResult()
                .getTypedValue();
    }

    /** CFG-9: an id the process supplied is its own input handed back: a string at any length, whatever the limit. */
    @ParameterizedTest(name = "a supplied message id of {0} characters with the limit 10")
    @ValueSource(ints = {9, 10, 11, 60})
    void aSuppliedMessageIdIsStoredUnconverted(int length) {
        start(true, 10);
        String id = "i".repeat(length);

        ProcessInstance instance = send(id);

        List<ServiceBusReceivedMessage> sent =
                EmulatorSupport.receiveFromQueue("send-delegate", 1, Duration.ofSeconds(30));
        assertThat(sent)
                .singleElement()
                .satisfies(message -> assertThat(message.getMessageId()).isEqualTo(id));
        TypedValue value = stored(instance);
        assertThat(value).isInstanceOf(StringValue.class);
        assertThat(value.getValue()).isEqualTo(id);
    }

    /** The generated id (a UUID of 36 characters) is the connector's text: LongText, a JSON object value over the limit. */
    @Test
    void aGeneratedMessageIdOverTheLimitIsAJsonObjectValueThatReadsBackTheSame() {
        start(true, 10);

        ProcessInstance instance = send(null);

        List<ServiceBusReceivedMessage> sent =
                EmulatorSupport.receiveFromQueue("send-delegate", 1, Duration.ofSeconds(30));
        assertThat(sent).singleElement().satisfies(message -> {
            assertThat(message.getMessageId()).hasSize(36);
            TypedValue value = stored(instance);
            assertThat(value).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
            assertThat(value.getValue()).isEqualTo(message.getMessageId());
        });
    }

    @Test
    void withoutAJsonSerializerASendWhoseGeneratedMessageIdDoesNotFitIsRefusedBeforeAnythingIsSent() {
        start(false, 10);

        assertThatThrownBy(() -> send(null))
                .hasStackTraceContaining("Refused the Azure Service Bus operation 'servicebus-send' before the call")
                .hasStackTraceContaining("the message id has 36 characters and the string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(EmulatorSupport.queueStaysEmpty("send-delegate", Duration.ofSeconds(5)))
                .as("Service Bus saw no message")
                .isTrue();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the refused send leaves no process instance")
                .isZero();
    }

    @Test
    void withoutAJsonSerializerASuppliedMessageIdLongerThanTheLimitIsSentAndStoredAsAString() {
        start(false, 10);

        ProcessInstance instance = send("j".repeat(11));

        assertThat(EmulatorSupport.receiveFromQueue("send-delegate", 1, Duration.ofSeconds(30)))
                .singleElement()
                .satisfies(message -> assertThat(message.getMessageId()).isEqualTo("j".repeat(11)));
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
    }

    @Test
    void withoutAJsonSerializerAMessageIdThatFitsIsSentAndStoredAsAString() {
        start(false, 10);

        ProcessInstance instance = send("k".repeat(10));

        assertThat(EmulatorSupport.receiveFromQueue("send-delegate", 1, Duration.ofSeconds(30)))
                .singleElement()
                .satisfies(message -> assertThat(message.getMessageId()).isEqualTo("k".repeat(10)));
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
    }

    @Test
    void withTheDefaultLimitAGeneratedIdNeedsNoJsonSerializer() {
        start(false, null);

        ProcessInstance instance = send(null);

        List<ServiceBusReceivedMessage> sent =
                EmulatorSupport.receiveFromQueue("send-delegate", 1, Duration.ofSeconds(30));
        assertThat(sent).singleElement().satisfies(message -> {
            assertThat(message.getMessageId()).hasSize(36);
            assertThat(stored(instance).getValue()).isEqualTo(message.getMessageId());
        });
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
    }
}
