/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/** The outbound SNS side, including the fan-out to SQS queues, against LocalStack. */
class SnsPublishTest {

    static final AwsSqsSnsConnectorPlugin PLUGIN = EngineSupport.plugin();
    static final ObjectMapper JSON = new ObjectMapper();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/sns-publish.bpmn")
    void messageFansOutToRawAndEnvelopeSubscribers() throws Exception {
        String topic = LocalStackSupport.createTopic("fanout");
        String raw = LocalStackSupport.createQueue("raw");
        String wrapped = LocalStackSupport.createQueue("wrapped");
        LocalStackSupport.subscribe(topic, raw, true);
        LocalStackSupport.subscribe(topic, wrapped, false);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "sns-publish",
                        "order-9",
                        Variables.putValue("topic", topic)
                                .putValue("payload", Map.of("status", "confirmed"))
                                .putValue("subject", "Order confirmed")
                                .putValue("attributes", Map.of("status", "confirmed", "amount", 12)));

        Message rawMessage = LocalStackSupport.drain(raw, 1).get(0);
        assertThat(rawMessage.body()).isEqualTo("{\"status\":\"confirmed\"}");
        assertThat(rawMessage.messageAttributes().get("status").stringValue()).isEqualTo("confirmed");
        assertThat(rawMessage.messageAttributes().get("operaton-business-key").stringValue())
                .isEqualTo("order-9");

        Message wrappedMessage = LocalStackSupport.drain(wrapped, 1).get(0);
        JsonNode envelope = JSON.readTree(wrappedMessage.body());
        assertThat(envelope.get("Type").asText()).isEqualTo("Notification");
        assertThat(envelope.get("TopicArn").asText()).isEqualTo(topic);
        assertThat(envelope.get("Subject").asText()).isEqualTo("Order confirmed");
        assertThat(envelope.get("Message").asText()).isEqualTo("{\"status\":\"confirmed\"}");
        assertThat(envelope.get("MessageAttributes").get("amount").get("Type").asText())
                .isEqualTo("Number");
    }

    @Test
    @Deployment(resources = "bpmn/sns-publish-then-fail.bpmn")
    void nothingIsPublishedWhenTheTransactionRollsBack() {
        String topic = LocalStackSupport.createTopic("rollback");
        String queue = LocalStackSupport.createQueue("rollback-sub");
        LocalStackSupport.subscribe(topic, queue, true);
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "sns-publish-then-fail",
                        Variables.putValue("topic", topic).putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(LocalStackSupport.peek(queue, Duration.ofSeconds(2))).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/sns-publish-immediate.bpmn")
    void immediateModeReturnsTheMessageId() {
        String topic = LocalStackSupport.createTopic("immediate");
        String queue = LocalStackSupport.createQueue("immediate-sub");
        LocalStackSupport.subscribe(topic, queue, true);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "sns-publish-immediate",
                        Variables.putValue("topic", topic).putValue("payload", "now"));

        Object id = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("sentId")
                .singleResult()
                .getValue();
        assertThat((String) id).isNotBlank();
        assertThat(LocalStackSupport.drain(queue, 1).get(0).body()).isEqualTo("now");
    }

    @Test
    @Deployment(resources = "bpmn/sns-publish-class-delegate.bpmn")
    void delegateByClassNameFindsTheConnectionsThroughTheEngineAndPublishesInFifoSequence() {
        String topic = LocalStackSupport.createFifoTopic("fifotopic");
        String queue = LocalStackSupport.createFifoQueue("fifo-sub");
        LocalStackSupport.subscribe(topic, queue, true);
        List<String> instanceIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            instanceIds.add(engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sns-publish-class-delegate",
                            Variables.putValue("topic", topic)
                                    .putValue("payload", "e" + i)
                                    .putValue("groupId", "orders"))
                    .getId());
        }

        // The connector publishes synchronously (IMMEDIATE), so the order it controls is the order of the
        // SNS-assigned FIFO sequence numbers, which must rise with every publish on the one message group.
        List<BigInteger> sequenceNumbers = instanceIds.stream()
                .map(id -> {
                    HistoricVariableInstance sequenceNumber = engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(id)
                            .variableName("snsSequenceNumber")
                            .singleResult();
                    assertThat(sequenceNumber)
                            .as("snsSequenceNumber of instance %s", id)
                            .isNotNull();
                    return new BigInteger((String) sequenceNumber.getValue());
                })
                .toList();
        assertThat(sequenceNumbers).isSorted().doesNotHaveDuplicates();

        // The order of arrival on the SQS side is deliberately not asserted: LocalStack 3.8 delivers SNS to
        // SQS subscribers through a thread pool (sns/publisher.py, PublishDispatcher), so two publishes in quick
        // succession can arrive out of order although their sequence numbers rise (its sns/provider.py says so).
        List<Message> messages = LocalStackSupport.drain(queue, 5);

        assertThat(messages).extracting(Message::body).containsExactlyInAnyOrder("e0", "e1", "e2", "e3", "e4");
        assertThat(messages).allSatisfy(m -> {
            assertThat(m.attributes().get(MessageSystemAttributeName.MESSAGE_GROUP_ID))
                    .isEqualTo("orders");
            // each body arrives from the instance that published it
            assertThat(m.messageAttributes()).containsKey("operaton-process-instance-id");
            String instanceId =
                    m.messageAttributes().get("operaton-process-instance-id").stringValue();
            assertThat(m.body()).isEqualTo("e" + instanceIds.indexOf(instanceId));
        });
    }
}
