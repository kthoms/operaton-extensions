/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.services.sqs.model.Message;

/** The outbound SQS side against an embedded engine and a real SQS (LocalStack). */
class SqsSendTest {

    static final AwsSqsSnsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static Object historic(ProcessInstance instance, String variable) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult()
                .getValue();
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send.bpmn")
    void connectorSendsAfterCommitWithProcessAttributesAndByQueueName() {
        String url = LocalStackSupport.createQueue("send");
        RuntimeService runtime = engine.getRuntimeService();

        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "sqs-send",
                "order-4711",
                Variables.putValue("queue", LocalStackSupport.queueName(url))
                        .putValue("payload", Map.of("orderId", "order-4711"))
                        .putValue("attributes", Map.of("priority", 5, "channel", "web")));

        List<Message> messages = LocalStackSupport.drain(url, 1);
        assertThat(messages).hasSize(1);
        Message message = messages.get(0);
        assertThat(message.body()).isEqualTo("{\"orderId\":\"order-4711\"}");
        assertThat(message.messageAttributes().get("priority").dataType()).isEqualTo("Number");
        assertThat(message.messageAttributes().get("priority").stringValue()).isEqualTo("5");
        assertThat(message.messageAttributes().get("channel").stringValue()).isEqualTo("web");
        assertThat(message.messageAttributes()
                        .get("operaton-process-instance-id")
                        .stringValue())
                .isEqualTo(instance.getId());
        assertThat(message.messageAttributes().get("operaton-business-key").stringValue())
                .isEqualTo("order-4711");
        assertThat(message.messageAttributes().get("operaton-activity-id").stringValue())
                .isEqualTo("send");
        assertThat(message.messageAttributes()
                        .get("operaton-process-definition-id")
                        .stringValue())
                .startsWith("sqs-send:");
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send-then-fail.bpmn")
    void nothingIsSentWhenTheTransactionRollsBack() {
        String url = LocalStackSupport.createQueue("rollback");
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "sqs-send-then-fail", Variables.putValue("queue", url).putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(LocalStackSupport.peek(url, Duration.ofSeconds(2))).isEmpty();
        assertThat(LocalStackSupport.depth(url)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send-delegate.bpmn")
    void delegateSendsAfterCommit() {
        String url = LocalStackSupport.createQueue("delegate");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "sqs-send-delegate", Variables.putValue("queue", url).putValue("payload", "hello"));

        List<Message> messages = LocalStackSupport.drain(url, 1);
        assertThat(messages.get(0).body()).isEqualTo("hello");
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send-immediate.bpmn")
    void immediateModeReturnsTheMessageId() {
        String url = LocalStackSupport.createQueue("immediate");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "sqs-send-immediate", Variables.putValue("queue", url).putValue("payload", "now"));

        String id = (String) historic(instance, "sentId");
        assertThat(id).isNotBlank();
        assertThat(LocalStackSupport.drain(url, 1).get(0).messageId()).isEqualTo(id);
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send-delegate.bpmn")
    void fifoOrderIsKeptAndTheSequenceNumberIsReturned() {
        String url = LocalStackSupport.createFifoQueue("fifo");
        for (int i = 0; i < 6; i++) {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "sqs-send-delegate",
                            Variables.putValue("queue", url)
                                    .putValue("payload", "m" + i)
                                    .putValue("groupId", "g1")
                                    .putValue("mode", i == 0 ? "IMMEDIATE" : "AFTER_COMMIT"));
            if (i == 0) {
                assertThat((String) historic(instance, "sqsMessageId")).isNotBlank();
                assertThat((String) historic(instance, "sqsSequenceNumber")).isNotBlank();
            }
        }

        List<Message> messages = LocalStackSupport.drain(url, 6);

        assertThat(messages).extracting(Message::body).containsExactly("m0", "m1", "m2", "m3", "m4", "m5");
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send.bpmn")
    void delayedMessageIsNotVisibleImmediately() {
        String url = LocalStackSupport.createQueue("delay");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "sqs-send",
                        Variables.putValue("queue", url)
                                .putValue("payload", "later")
                                .putValue("delaySeconds", 6));

        // the send runs on the sender threads, after the command returned: wait for it to reach the queue (delayed)
        await().atMost(Duration.ofSeconds(3)).until(() -> LocalStackSupport.depth(url) == 1);
        assertThat(LocalStackSupport.peek(url, Duration.ofMillis(500))).isEmpty();
        assertThat(LocalStackSupport.drain(url, 1)).hasSize(1);
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send.bpmn")
    void unknownQueueFailsTheTaskAndRollsBack() {
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "sqs-send", Variables.putValue("queue", "no-such-queue").putValue("payload", "x")))
                .hasMessageContaining("Queue 'no-such-queue' does not exist");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send.bpmn")
    void invalidMessageFailsLoudlyBeforeTheCommit() {
        String url = LocalStackSupport.createFifoQueue("nogroup");
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "sqs-send", Variables.putValue("queue", url).putValue("payload", "x")))
                .hasMessageContaining("messageGroupId is required");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }
}
