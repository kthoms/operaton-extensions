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

import io.github.kthoms.operaton.connector.nats.connector.NatsPublishConnector;
import io.github.kthoms.operaton.connector.nats.publisher.NatsDeliveryException;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.publisher.PublishResult;
import io.nats.client.Message;
import io.nats.client.Subscription;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.ConnectorRequest;

/** The publish side against an embedded engine and a real NATS server with JetStream. */
class PublishTest {

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static VariableMap variables(String subject) {
        return Variables.putValue("subject", subject).putValue("payload", Map.of("orderId", "o-1", "amount", 12));
    }

    private static Message awaitMessage(Subscription subscription) throws InterruptedException {
        Message message = subscription.nextMessage(Duration.ofSeconds(5));
        assertThat(message).as("a message on the subscription").isNotNull();
        return message;
    }

    @Test
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void coreConnectorPublishesAfterCommitWithProcessAndExplicitHeaders() throws Exception {
        String subject = NatsTestServer.unique("orders.created");
        Subscription subscription = NatsTestServer.client().subscribe(subject);
        NatsTestServer.client().flush(Duration.ofSeconds(2));

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("publish-connector", "bk-1", variables(subject));

        Message message = awaitMessage(subscription);
        assertThat(new String(message.getData(), StandardCharsets.UTF_8)).contains("\"orderId\":\"o-1\"");
        assertThat(message.getHeaders().getFirst("Operaton-Process-Instance-Id"))
                .isEqualTo(instance.getId());
        assertThat(message.getHeaders().getFirst("Operaton-Business-Key")).isEqualTo("bk-1");
        assertThat(message.getHeaders().getFirst("Operaton-Activity-Id")).isEqualTo("publish");
        assertThat(message.getHeaders().getFirst("Event-Type")).isEqualTo("order-event");
        assertThat(message.getHeaders().getFirst("Priority")).isEqualTo("7");
        subscription.unsubscribe();
    }

    @Test
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void jetStreamConnectorStoresTheMessageInTheStreamAndDeduplicatesOnTheMessageId() {
        String subject = NatsTestServer.unique("orders.stored");
        String stream = NatsTestServer.createStream("stored", subject);
        VariableMap variables = variables(subject)
                .putValue("jetStream", true)
                .putValue("stream", stream)
                .putValue("messageId", "m-1");

        engine.getRuntimeService().startProcessInstanceByKey("publish-connector", "bk-2", variables);
        engine.getRuntimeService().startProcessInstanceByKey("publish-connector", "bk-3", variables);

        List<Message> stored = NatsTestServer.read(stream, subject, Duration.ofSeconds(3));
        assertThat(stored)
                .as("the second publish with the same messageId is a duplicate")
                .hasSize(1);
        assertThat(stored.get(0).getHeaders().getFirst("Nats-Msg-Id")).isEqualTo("m-1");
        assertThat(stored.get(0).getHeaders().getFirst("Operaton-Business-Key")).isEqualTo("bk-2");
    }

    @Test
    @Deployment(resources = "bpmn/publish-then-fail.bpmn")
    void nothingIsPublishedWhenTheEngineTransactionRollsBack() throws Exception {
        String subject = NatsTestServer.unique("orders.rolledback");
        String stream = NatsTestServer.createStream("rolledback", subject);
        Subscription subscription = NatsTestServer.client().subscribe(subject);
        NatsTestServer.client().flush(Duration.ofSeconds(2));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "publish-then-fail",
                                variables(subject).putValue("jetStream", true).putValue("stream", stream)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("boom");

        assertThat(subscription.nextMessage(Duration.ofSeconds(1))).isNull();
        assertThat(NatsTestServer.messages(stream)).isZero();
        subscription.unsubscribe();
    }

    @Test
    @Deployment(resources = "bpmn/publish-delegate.bpmn")
    void delegatePublishesImmediatelyAndReportsTheStreamSequence() {
        String subject = NatsTestServer.unique("orders.immediate");
        String stream = NatsTestServer.createStream("immediate", subject);
        VariableMap variables = variables(subject).putValue("stream", stream).putValue("messageId", "d-1");

        ProcessInstance first = engine.getRuntimeService().startProcessInstanceByKey("publish-delegate", variables);
        ProcessInstance second = engine.getRuntimeService().startProcessInstanceByKey("publish-delegate", variables);

        assertThat(history(first, "confirmed")).isEqualTo(true);
        assertThat(history(first, "sequence")).isEqualTo(1L);
        assertThat(history(first, "duplicate")).isEqualTo(false);
        assertThat(history(second, "duplicate")).isEqualTo(true);
        assertThat(NatsTestServer.messages(stream)).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/publish-delegate.bpmn")
    void anImmediatePublishThatFailsFailsTheEngineTransactionAndLeavesNoProcessInstance() {
        String subject = NatsTestServer.unique("orders.immediate.fail");
        String stream = NatsTestServer.createStream("immediate-fail", subject);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "publish-delegate",
                                variables(NatsTestServer.unique("orders.unstored"))
                                        .putValue("stream", stream)
                                        .putValue("messageId", "f-1")))
                .isInstanceOf(Exception.class);

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("publish-delegate")
                        .count())
                .as("the failed IMMEDIATE publish rolled the start back")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("publish-delegate")
                        .count())
                .isZero();
        assertThat(NatsTestServer.messages(stream)).isZero();
    }

    private static Object history(ProcessInstance instance, String name) {
        HistoricVariableInstance variable = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        assertThat(variable).as("variable " + name).isNotNull();
        return variable.getValue();
    }

    @Test
    void jetStreamPublishToASubjectNoStreamStoresFails() {
        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder(NatsTestServer.unique("nowhere"))
                                .jetStream(true)
                                .timeout(Duration.ofSeconds(2))
                                .build()))
                .isInstanceOf(NatsDeliveryException.class)
                .hasMessageContaining("failed");
    }

    @Test
    void jetStreamPublishToTheWrongStreamFails() {
        String subject = NatsTestServer.unique("orders.expected");
        NatsTestServer.createStream("actual", subject);
        String other = NatsTestServer.createStream("other", NatsTestServer.unique("other.subject"));

        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder(subject).jetStream(true).stream(other)
                                .build()))
                .isInstanceOf(NatsDeliveryException.class)
                .hasMessageContaining("JetStream error code")
                .satisfies(e -> assertThat(e.getCause()).hasMessageContaining("expected stream"));
    }

    @Test
    void corePublishWithoutSubscribersIsAcceptedAndDropped() {
        PublishResult result = PLUGIN.getServers()
                .get("main")
                .publisher()
                .sendNow(OutboundMessage.builder(NatsTestServer.unique("nobody"))
                        .text("x")
                        .build());

        assertThat(result.jetStream()).isFalse();
        assertThat(result.sequence()).isZero();
    }

    @Test
    void bodyLargerThanTheServersMaxPayloadIsRefusedWithTheLimit() {
        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder("big.body")
                                .body(new byte[2 * 1024 * 1024])
                                .build()))
                .isInstanceOf(NatsDeliveryException.class)
                .hasMessageContaining("max_payload");
    }

    @Test
    void afterCommitOutsideAnEngineCommandFails() {
        assertThatThrownBy(() -> PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .sendAfterCommit(OutboundMessage.builder("q.x").build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no engine command is active");
    }

    private static void execute(String... namesAndValues) {
        ConnectorRequest<?> request =
                Connectors.getConnector(NatsPublishConnector.ID).createRequest();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            request.setRequestParameter(namesAndValues[i], namesAndValues[i + 1]);
        }
        request.execute();
    }

    @Test
    void unknownConnectorParameterIsRejected() {
        assertThatThrownBy(() -> execute("subjct", "typo"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Unknown parameter 'subjct'");
    }

    @Test
    void missingSubjectIsRejected() {
        assertThatThrownBy(() -> execute("body", "x")).hasMessageContaining("parameter 'subject' is required");
    }

    @Test
    void streamWithoutJetStreamIsRejected() {
        assertThatThrownBy(() -> execute("subject", "a.b", "stream", "S")).hasMessageContaining("need jetStream=true");
    }

    @Test
    void timeoutAndNumbersAreBoundedAndFinite() {
        assertThatThrownBy(() -> execute("subject", "a.b", "timeoutMs", "0"))
                .hasMessageContaining("between 1 and 60000");
        assertThatThrownBy(() -> execute("subject", "a.b", "timeoutMs", "3600000"))
                .hasMessageContaining("between 1 and 60000");
        assertThatThrownBy(() -> execute("subject", "a.b", "timeoutMs", "abc"))
                .hasMessageContaining("must be a number");
        org.operaton.connect.spi.ConnectorRequest<?> request =
                Connectors.getConnector(NatsPublishConnector.ID).createRequest();
        request.setRequestParameter("subject", "a.b");
        request.setRequestParameter("timeoutMs", Double.POSITIVE_INFINITY);
        assertThatThrownBy(request::execute).hasMessageContaining("finite");
    }

    @Test
    void pluginShorthandBuildsOneDefaultServerFromPlainValues() {
        NatsConnectorPlugin plain = new NatsConnectorPlugin();
        plain.setUrls(" nats://h1:4222 , nats://h2:4222 ");
        plain.setUsername("u");
        plain.setPassword("s3cr3t");
        plain.setDeliveryFailureModeName("throw");
        try {
            assertThat(plain.getServers().names()).containsExactly("default");
            assertThat(plain.getServers().get(null).config().describe())
                    .contains("h1")
                    .contains("h2");
            assertThat(plain.getServers().get(null).config().toString()).doesNotContain("s3cr3t");
        } finally {
            plain.close();
        }
    }
}
