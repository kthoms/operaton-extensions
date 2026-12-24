/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.storage.queue.QueueClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** Receive, peek and delete from BPMN, as connectors and as delegates, against a real queue service. */
class ReceiveEngineTest {

    static final AzureStorageQueueConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static Object variable(String processInstanceId, String name) {
        var variable = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult();
        return variable == null ? null : variable.getValue();
    }

    private static VariableMap vars(String queue) {
        return Variables.createVariables().putValue("queue", queue);
    }

    private static QueueClient fill(String queue, String... bodies) {
        QueueClient client = AzuriteSupport.admin(queue);
        for (String body : bodies) {
            client.sendMessage(body);
        }
        return client;
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void receiveStoresTheMessagesAndTheFirstOnesFields() {
        String queue = AzuriteSupport.newQueue();
        fill(queue, "first", "second", "third");
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", vars(queue).putValue("maxMessages", 2))
                .getId();
        assertThat(variable(id, "queueCount")).isEqualTo(2L);
        assertThat(variable(id, "queueBody")).isEqualTo("first");
        assertThat(variable(id, "queueDequeueCount")).isEqualTo(1L);
        assertThat(variable(id, "queuePopReceipt")).asString().isNotBlank();
        assertThat(variable(id, "queueMessageId")).asString().isNotBlank();
        assertThat(variable(id, "queueMessages").toString())
                .contains("\"body\":\"first\"")
                .contains("\"body\":\"second\"");
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void anEmptyQueueIsNotAnErrorAndTheFirstMessageVariablesAreNull() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", vars(queue).putValue("resultPrefix", "got"))
                .getId();
        assertThat(variable(id, "gotCount")).isEqualTo(0L);
        assertThat(variable(id, "gotBody")).isNull();
        assertThat(variable(id, "gotMessageId")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void maxMessagesIsBoundedByTheConnection() {
        String queue = AzuriteSupport.newQueue();
        fill(queue, "x");
        // the cap (32) passes, cap + 1 fails and takes nothing from the queue
        engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", vars(queue).putValue("maxMessages", 32));
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "receive-delegate", vars(queue).putValue("maxMessages", 33)))
                .hasMessageContaining("maxMessages");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "receive-delegate", vars(queue).putValue("maxMessages", 0)))
                .hasMessageContaining("maxMessages");
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void theVisibilityTimeoutKeepsTheMessageFromOthers() {
        String queue = AzuriteSupport.newQueue();
        fill(queue, "mine");
        engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", vars(queue).putValue("visibilityTimeout", "PT5M"));
        assertThat(AzuriteSupport.admin(queue).receiveMessages(1).stream().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/peek-delegate.bpmn")
    void peekLeavesTheQueueUntouched() {
        String queue = AzuriteSupport.newQueue();
        fill(queue, "look");
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("peek-delegate", vars(queue))
                .getId();
        assertThat(variable(id, "queueBody")).isEqualTo("look");
        assertThat(variable(id, "queuePopReceipt")).isNull();
        assertThat(AzuriteSupport.admin(queue).receiveMessages(1).stream().count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = {"bpmn/receive-delegate.bpmn", "bpmn/delete-delegate.bpmn"})
    void deleteRemovesTheMessageAndAStaleReceiptFails() {
        String queue = AzuriteSupport.newQueue();
        fill(queue, "to delete");
        String received = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", vars(queue))
                .getId();
        String messageId = (String) variable(received, "queueMessageId");
        String receipt = (String) variable(received, "queuePopReceipt");
        VariableMap delete = vars(queue).putValue("messageId", messageId).putValue("popReceipt", receipt);

        engine.getRuntimeService().startProcessInstanceByKey("delete-delegate", delete);
        assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                        .count())
                .isZero();

        // the message is gone: deleting again is a failure, not a silent success
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("delete-delegate", delete))
                .hasMessageContaining("does not know the message")
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain(receipt);
                    }
                });
    }

    @Test
    @Deployment(resources = {"bpmn/receive-connector.bpmn", "bpmn/delete-connector.bpmn", "bpmn/peek-connector.bpmn"})
    void theConnectorsDoTheSame() {
        String queue = AzuriteSupport.newQueue();
        fill(queue, "via connector");
        String peeked = engine.getRuntimeService()
                .startProcessInstanceByKey("peek-connector", vars(queue))
                .getId();
        assertThat(variable(peeked, "body")).isEqualTo("via connector");

        String received = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-connector", vars(queue))
                .getId();
        assertThat(variable(received, "count")).isEqualTo(1L);
        assertThat(variable(received, "dequeueCount")).isEqualTo(1L);
        String deleted = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delete-connector",
                        vars(queue)
                                .putValue("messageId", variable(received, "messageId"))
                                .putValue("popReceipt", variable(received, "popReceipt")))
                .getId();
        assertThat(variable(deleted, "deleted")).isEqualTo(true);
        assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/receive-connector.bpmn")
    void theReceiveConnectorOutputsAreNullForAnEmptyQueueAndNeverUnknownNames() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-connector", vars(queue))
                .getId();
        assertThat(variable(id, "count")).isEqualTo(0L);
        assertThat(variable(id, "messageId")).isNull();
        assertThat(variable(id, "popReceipt")).isNull();
        assertThat(variable(id, "body")).isNull();
        assertThat(variable(id, "dequeueCount")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void aMissingQueueFailsTheStepWithStatusAndCode() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("receive-delegate", vars("no-such-queue-z")))
                .hasMessageContaining("HTTP 404 QueueNotFound");
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void aBase64LookingMessageIsReturnedAsStoredWhenTheConnectionEncodesText() {
        String queue = AzuriteSupport.newQueue();
        String stored =
                java.util.Base64.getEncoder().encodeToString("plain".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        fill(queue, stored);
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", vars(queue))
                .getId();
        assertThat(variable(id, "queueBody")).isEqualTo(stored);
    }
}
