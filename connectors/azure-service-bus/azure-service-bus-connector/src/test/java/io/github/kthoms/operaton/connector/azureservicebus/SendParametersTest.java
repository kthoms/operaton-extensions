/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Parameter handling of {@code servicebus-send}, on an embedded engine and the Service Bus emulator. */
class SendParametersTest {

    static final AzureServiceBusConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send-unknown-parameter.bpmn")
    void theConnectorRejectsAnUnknownParameterAndNamesTheKnownOnes() {
        assertThatThrownBy(
                        () -> engine.getRuntimeService().startProcessInstanceByKey("servicebus-send-unknown-parameter"))
                .hasMessageContaining("Unknown parameter 'quue'")
                .hasMessageContaining("queue");
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void anExplicitPropertyWinsOverAProcessPropertyOfTheSameName() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send",
                        "bk-1",
                        Variables.putValue("queue", "send-props")
                                .putValue("payload", "x")
                                .putValue("properties", Map.of("operaton-business-key", "override")));

        ServiceBusReceivedMessage message = EmulatorSupport.receiveFromQueue("send-props", 1, Duration.ofSeconds(30))
                .get(0);
        assertThat(message.getApplicationProperties())
                .containsEntry("operaton-business-key", "override")
                .containsEntry("operaton-activity-id", "send");
    }

    @Test
    @Deployment(resources = "bpmn/servicebus-send.bpmn")
    void aMapPayloadIsSentAsJsonAndAMessageIdIsGeneratedWhenNoneIsGiven() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "servicebus-send",
                        Variables.putValue("queue", "send-props").putValue("payload", Map.of("a", 1)));

        ServiceBusReceivedMessage message = EmulatorSupport.receiveFromQueue("send-props", 1, Duration.ofSeconds(30))
                .get(0);
        assertThat(message.getBody().toString()).isEqualTo("{\"a\":1}");
        assertThat(message.getMessageId()).hasSize(36);
    }
}
