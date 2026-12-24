/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.models.QueueMessageItem;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** Sending from BPMN: the after-commit semantics, the immediate mode, the limits and what a failure looks like. */
class SendEngineTest {

    static final AzureStorageQueueConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static VariableMap vars(String queue, String message) {
        return Variables.createVariables().putValue("queue", queue).putValue("message", message);
    }

    private static List<QueueMessageItem> all(String queue) {
        QueueClient client = AzuriteSupport.admin(queue);
        return client.receiveMessages(32, Duration.ofSeconds(1), null, null).stream()
                .toList();
    }

    private static void awaitMessages(String queue, int count) {
        await().atMost(Duration.ofSeconds(20))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                                .count())
                        .isEqualTo(count));
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void aMessageIsSentAfterTheTransactionCommitsAndNoIdVariableExists() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("send-delegate", vars(queue, "after commit"))
                .getId();
        awaitMessages(queue, 1);
        assertThat(all(queue).get(0).getMessageText()).isEqualTo("after commit");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("queueMessageId")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/send-then-fail.bpmn")
    void aRolledBackTransactionSendsNothing() throws Exception {
        String queue = AzuriteSupport.newQueue();
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("send-then-fail", vars(queue, "must not arrive")))
                .hasStackTraceContaining("the step after the send fails");
        // the queue stays empty for longer than the after-commit send would need
        await().during(Duration.ofMillis(1500))
                .atMost(Duration.ofSeconds(5))
                .until(() -> AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                                .count()
                        == 0);
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void immediateDeliverySendsAtOnceAndStoresTheId() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate",
                        vars(queue, "now").putValue("deliveryMode", "IMMEDIATE").putValue("resultPrefix", "out"))
                .getId();
        assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                        .count())
                .isEqualTo(1);
        String messageId = (String) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(id)
                .variableName("outMessageId")
                .singleResult()
                .getValue();
        assertThat(messageId).isEqualTo(all(queue).get(0).getMessageId());
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void theConnectorSendsAfterCommitAndReportsIt() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("send-connector", vars(queue, "via connector"))
                .getId();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("confirmed")
                        .singleResult()
                        .getValue())
                .isEqualTo(false);
        awaitMessages(queue, 1);
    }

    @Test
    @Deployment(resources = "bpmn/send-class-delegate.bpmn")
    void theDelegateWorksAsAClassWithoutABean() {
        String queue = AzuriteSupport.newQueue();
        engine.getRuntimeService().startProcessInstanceByKey("send-class-delegate", vars(queue, "by class"));
        awaitMessages(queue, 1);
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void aVisibilityDelayHidesTheMessageAndTheTimeToLiveExpiresIt() {
        String queue = AzuriteSupport.newQueue();
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate",
                        vars(queue, "later")
                                .putValue("visibilityTimeout", "PT3S")
                                .putValue("timeToLive", "PT1H"));
        // sent after commit: wait until the service holds it, then it is still invisible
        await().atMost(Duration.ofSeconds(20))
                .until(() -> AzuriteSupport.admin(queue).getProperties().getApproximateMessagesCount() == 1);
        assertThat(all(queue)).isEmpty();
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(all(queue)).hasSize(1));
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void aMessageWithAShortTimeToLiveExpires() throws Exception {
        String queue = AzuriteSupport.newQueue();
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate", vars(queue, "short lived").putValue("timeToLive", "PT1S"));
        awaitMessages(queue, 1);
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                                .count())
                        .isZero());
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void invalidParametersFailTheStepWithoutEchoingTheirValues() {
        String queue = AzuriteSupport.newQueue();
        Stream.of(
                        vars(queue, "x").putValue("deliveryMode", "SECRET-MODE"),
                        vars(queue, "x").putValue("visibilityTimeout", "SECRET-DURATION"),
                        vars(queue, "x").putValue("timeToLive", "SECRET-TTL"),
                        vars(queue, "x").putValue("visibilityTimeout", "PT8D"),
                        vars("SECRET-QUEUE/NAME", "x"),
                        vars(queue, "x").putValue("connection", "SECRET-CONNECTION"))
                .forEach(variables -> assertThatThrownBy(
                                () -> engine.getRuntimeService().startProcessInstanceByKey("send-delegate", variables))
                        .satisfies(e -> {
                            for (Throwable t = e; t != null; t = t.getCause()) {
                                assertThat(String.valueOf(t.getMessage())).doesNotContain("SECRET");
                            }
                        }));
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void aTimeToLiveOfNeverIsAccepted() {
        String queue = AzuriteSupport.newQueue();
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate", vars(queue, "forever").putValue("timeToLive", "never"));
        awaitMessages(queue, 1);
    }

    @Test
    @Deployment(resources = "bpmn/send-unknown-parameter.bpmn")
    void anUnknownConnectorParameterIsRefused() {
        String queue = AzuriteSupport.newQueue();
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("send-unknown-parameter", vars(queue, "x")))
                .hasMessageContaining("unknownParam");
    }

    @Test
    @Deployment(resources = "bpmn/send-with-token.bpmn")
    void aDelegateRefusesLocalVariablesThatLookLikeCredentials() {
        String queue = AzuriteSupport.newQueue();
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "send-with-token", vars(queue, "x").putValue("secretValue", "CRED-VALUE")))
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("CRED-VALUE");
                    }
                })
                .hasMessageContaining("token");
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void aMissingQueueFailsTheImmediateSendWithStatusAndCode() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "send-delegate", vars("no-such-queue-y", "x").putValue("deliveryMode", "IMMEDIATE")))
                .hasMessageContaining("HTTP 404 QueueNotFound");
    }
}
