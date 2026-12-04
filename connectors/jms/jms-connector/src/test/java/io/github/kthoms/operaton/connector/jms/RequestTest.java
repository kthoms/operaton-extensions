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

import io.github.kthoms.operaton.connector.jms.consumer.NeverDeserialized;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import io.github.kthoms.operaton.connector.jms.publisher.JmsReplyTimeoutException;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.jms.publisher.ReplyMessage;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Request/reply over a temporary queue against an embedded engine and a real broker. */
class RequestTest {

    static final JmsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/request-connector.bpmn")
    void connectorReturnsTheReplyAsOutputParameters() {
        String queue = ArtemisBroker.unique("ask");
        try (Responder responder = new Responder(queue, question -> "answer to " + question)) {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "request-connector",
                            Variables.putValue("destination", queue)
                                    .putValue("question", "what time is it?")
                                    .putValue("timeoutMs", 10_000));

            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "answer"))
                    .isEqualTo("answer to what time is it?");
        }
    }

    @Test
    @Deployment(resources = "bpmn/request-delegate.bpmn")
    void delegateReturnsTheReplyAsLocalVariables() {
        String queue = ArtemisBroker.unique("ask-delegate");
        try (Responder responder = new Responder(queue, String::toUpperCase)) {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "request-delegate",
                            Variables.putValue("destination", queue)
                                    .putValue("question", "ping")
                                    .putValue("timeoutMs", 10_000));

            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "answer"))
                    .isEqualTo("PING");
        }
    }

    @Test
    void replyCarriesPropertiesAndCorrelation() {
        String queue = ArtemisBroker.unique("ask-props");
        try (Responder responder = new Responder(queue, question -> "ok")) {
            ReplyMessage reply = PLUGIN.getBrokers()
                    .get("main")
                    .publisher()
                    .request(OutboundMessage.builder(queue).text("x").build(), Duration.ofSeconds(10));

            assertThat(reply.body()).isEqualTo("ok");
            assertThat(reply.properties()).containsEntry("answeredBy", "responder");
            assertThat(responder.lastRequestId()).startsWith("ID:");
            assertThat(reply.correlationId()).isEqualTo(responder.lastRequestId());
            assertThat(reply.messageId()).startsWith("ID:").isNotEqualTo(responder.lastRequestId());
        }
    }

    @Test
    void timesOutLoudlyWhenNobodyAnswers() {
        String queue = ArtemisBroker.unique("ask-nobody");

        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .request(OutboundMessage.builder(queue).text("x").build(), Duration.ofMillis(500)))
                .isInstanceOf(JmsReplyTimeoutException.class)
                .hasMessageContaining("No reply to the request")
                .hasMessageContaining("500 ms");
        // the request stays in the queue: it was sent
        assertThat(ArtemisBroker.ready(queue)).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/request-connector.bpmn")
    void replyTimeoutFailsTheProcessInstanceStart() {
        String queue = ArtemisBroker.unique("ask-timeout");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "request-connector",
                                Variables.putValue("destination", queue)
                                        .putValue("question", "hello?")
                                        .putValue("timeoutMs", 300)))
                .hasStackTraceContaining("No reply to the request");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void nonPositiveTimeoutIsRejected() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .request(OutboundMessage.builder("q").build(), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout must be positive");
    }

    @Test
    void replyThatIsAnObjectMessageIsRefusedWithoutDeserializingIt() {
        String queue = ArtemisBroker.unique("ask-object");
        NeverDeserialized.reset();
        try (JMSContext context = ArtemisBroker.factory().createContext()) {
            context.createConsumer(context.createQueue(queue)).setMessageListener(request -> {
                try {
                    context.createProducer()
                            .send(request.getJMSReplyTo(), context.createObjectMessage(new NeverDeserialized()));
                } catch (JMSException e) {
                    throw new IllegalStateException(e);
                }
            });

            assertThatThrownBy(() -> PLUGIN.getBrokers()
                            .get("main")
                            .publisher()
                            .request(OutboundMessage.builder(queue).text("x").build(), Duration.ofSeconds(10)))
                    .isInstanceOf(JmsDeliveryException.class)
                    .hasMessageContaining("only text, bytes and map messages are supported")
                    .hasMessageContaining("ActiveMQObjectMessage");
            assertThat(NeverDeserialized.deserialized).isFalse();
        }
    }

    @Test
    void replyOverMaxReplyBytesIsRefusedBeforeItIsRead() {
        String queue = ArtemisBroker.unique("ask-big");
        try (Responder responder = new Responder(queue, question -> "y".repeat(100))) {
            assertThatThrownBy(() -> PLUGIN.getBrokers()
                            .get("main")
                            .publisher()
                            .request(OutboundMessage.builder(queue).text("x").build(), Duration.ofSeconds(10), 50))
                    .isInstanceOf(JmsDeliveryException.class)
                    .hasMessageContaining("more than the limit of 50 bytes (maxReplyBytes)");
        }
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .request(OutboundMessage.builder("q").build(), Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxReplyBytes must be positive");
    }
}
