/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A correlating subscription reaches waiting instances only. The same message name is used by an intermediate catch
 * event ({@code wait-message}) and by a message start event ({@code message-start}); a message for which no instance
 * waits must fail, not start a new instance through the start event. Runs against the embedded engine of the build
 * (every declared Operaton minor), no broker needed: the handler is the code that calls the engine.
 */
@Deployment(resources = {"bpmn/wait-message.bpmn", "bpmn/message-start.bpmn"})
class CorrelationEventsTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static MessageHandler handler() {
        AmqpSubscription subscription = AmqpSubscription.builder("payments")
                .queue("payments")
                .correlateMessage("payment-received")
                .businessKey("$.orderId")
                .variable("paidAmount", "$.amount")
                .build();
        return new MessageHandler(subscription, engine.getRuntimeService(), 2000, (ProcessEngineConfigurationImpl)
                engine.getProcessEngine().getProcessEngineConfiguration());
    }

    private static InboundMessage message(String orderId) {
        return new InboundMessage(
                "payments",
                "",
                "payments",
                false,
                "m-1",
                null,
                "application/json",
                null,
                Map.of(),
                "{\"orderId\":\"%s\",\"amount\":42}".formatted(orderId));
    }

    @Test
    void aMessageWithoutAWaitingInstanceFailsAndDoesNotStartTheMessageStartEvent() {
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> handler().handle(message("nobody-waits")))
                .isInstanceOf(MismatchingMessageCorrelationException.class);

        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("message-start")
                        .count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("wait-message")
                        .count())
                .isZero();
    }

    @Test
    void aMessageCorrelatesTheWaitingInstanceAndStartsNothingElse() {
        RuntimeService runtime = engine.getRuntimeService();
        String waiting =
                runtime.startProcessInstanceByKey("wait-message", "order-1").getId();

        handler().handle(message("order-1"));

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(waiting)
                        .count())
                .as("the waiting instance moved on to its end event")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(waiting)
                        .variableName("paidAmount")
                        .singleResult()
                        .getValue())
                .isEqualTo(42L);
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("message-start")
                        .count())
                .as("the message start event of the same name was not used")
                .isZero();
    }
}
