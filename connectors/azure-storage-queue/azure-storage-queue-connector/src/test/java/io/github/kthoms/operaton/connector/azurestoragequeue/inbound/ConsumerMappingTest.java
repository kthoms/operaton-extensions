/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzuriteSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.EngineSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.LogCapture;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * What the source expressions and the correlation rules do in a running engine (Spin JSON present): every value
 * source, an optional source, a text body, a correlation that must never start a process, a key over the limit.
 */
class ConsumerMappingTest {

    static final int LIMIT = 50;

    static final String EXPR = AzuriteSupport.newQueue();
    static final String EXPR_POISON = AzuriteSupport.newQueue();
    static final String NOKEY = AzuriteSupport.newQueue();
    static final String NOKEY_POISON = AzuriteSupport.newQueue();
    static final String TEXT = AzuriteSupport.newQueue();
    static final String TEXT_POISON = AzuriteSupport.newQueue();
    static final String NEVER = AzuriteSupport.newQueue();
    static final String NEVER_POISON = AzuriteSupport.newQueue();
    static final String BIGKEY = AzuriteSupport.newQueue();
    static final String BIGKEY_POISON = AzuriteSupport.newQueue();

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        plugin.setStringVariableLimit(LIMIT);
        Duration fast = Duration.ofMillis(100);
        plugin.setSubscriptions(List.of(
                InboundSubscription.builder("expr")
                        .queue(EXPR)
                        .startProcess("wait-task")
                        .businessKey("$.k")
                        .variable("constant", "const:x")
                        .variable("id", "messageId")
                        .variable("fromQueue", "queue")
                        .variable("inserted", "insertionTime")
                        .variable("expires", "expirationTime")
                        .variable("dotted", "$['a.b']")
                        .variable("indexed", "$.list[1]")
                        .variable("flag", "$.flag")
                        .variable("number", "$.n")
                        .variable("absent", "$.nothing?")
                        .poisonQueue(EXPR_POISON)
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("nokey")
                        .queue(NOKEY)
                        .startProcess("wait-task")
                        .businessKey("$.id?")
                        .poisonQueue(NOKEY_POISON)
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("text")
                        .queue(TEXT)
                        .startProcess("wait-task")
                        .bodyFormat(BodyFormat.TEXT)
                        .businessKey("messageId")
                        .variable("raw", "body")
                        .poisonQueue(TEXT_POISON)
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("never")
                        .queue(NEVER)
                        .correlateMessage("payment-received")
                        .correlationKey("orderId", "$.orderId")
                        .retryBackoff(Duration.ZERO)
                        .maxDequeueCount(2)
                        .poisonQueue(NEVER_POISON)
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("bigkey")
                        .queue(BIGKEY)
                        .correlateMessage("work-done")
                        .correlationKey("orderId", "$.orderId")
                        .poisonQueue(BIGKEY_POISON)
                        .pollInterval(fast)
                        .build()));
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static long count(String queue) {
        return AzuriteSupport.admin(queue).peekMessages(32, null, null).stream().count();
    }

    private static ProcessInstance instance(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .singleResult();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void everySourceExpressionYieldsItsValueInTheStartedProcess() {
        String messageId = AzuriteSupport.admin(EXPR)
                .sendMessage("{\"k\":\"expr-1\",\"a.b\":\"dotted-value\",\"list\":[\"zero\",\"one\"],"
                        + "\"flag\":true,\"n\":42}")
                .getMessageId();
        await().atMost(Duration.ofSeconds(30)).until(() -> instance("expr-1") != null);
        String id = instance("expr-1").getId();
        var runtime = engine.getRuntimeService();
        assertThat(runtime.getVariable(id, "constant")).isEqualTo("x");
        assertThat(runtime.getVariable(id, "id")).isEqualTo(messageId);
        assertThat(runtime.getVariable(id, "fromQueue")).isEqualTo(EXPR);
        assertThat(runtime.getVariable(id, "dotted")).isEqualTo("dotted-value");
        assertThat(runtime.getVariable(id, "indexed")).isEqualTo("one");
        assertThat(runtime.getVariable(id, "flag")).isEqualTo(true);
        assertThat(runtime.getVariable(id, "number")).isEqualTo(42L);
        long inserted = (Long) runtime.getVariable(id, "inserted");
        long expires = (Long) runtime.getVariable(id, "expires");
        assertThat(inserted)
                .isGreaterThan(System.currentTimeMillis() - 120_000)
                .isLessThanOrEqualTo(System.currentTimeMillis());
        assertThat(expires).isGreaterThan(inserted);
        // an optional source without a value sets no variable
        assertThat(runtime.getVariableLocal(id, "absent")).isNull();
        assertThat(runtime.createVariableInstanceQuery()
                        .processInstanceIdIn(id)
                        .variableName("absent")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anOptionalBusinessKeyWithoutAValueIsPoisonNotAStartWithoutKey() {
        try (LogCapture log = LogCapture.ofConnector()) {
            AzuriteSupport.admin(NOKEY).sendMessage("{\"other\":\"SECRET-NOKEY-PAYLOAD\"}");
            await().atMost(Duration.ofSeconds(30)).until(() -> count(NOKEY_POISON) == 1);
            assertThat(log.has(ch.qos.logback.classic.Level.ERROR, "the business key"))
                    .isTrue();
            assertThat(log.text()).doesNotContain("SECRET-NOKEY-PAYLOAD");
        }
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("wait-task")
                        .processInstanceBusinessKey("never-none")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aTextBodyThatIsNotJsonIsMappedWhenTheBodyFormatIsText() {
        AzuriteSupport.admin(TEXT).sendMessage("plain text, not { json");
        await().atMost(Duration.ofSeconds(30))
                .until(() -> !engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .variableValueEquals("raw", "plain text, not { json")
                        .list()
                        .isEmpty());
        assertThat(count(TEXT_POISON)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/message-start.bpmn")
    void aCorrelatingSubscriptionNeverStartsAProcessByAStartMessage() {
        // the process has a start event for the message "payment-received", and no instance waits for it
        AzuriteSupport.admin(NEVER).sendMessage("{\"orderId\":\"o-1\"}");
        // retried (max-dequeue-count 2), then poison: nothing correlated, nothing started
        await().atMost(Duration.ofSeconds(30)).until(() -> count(NEVER_POISON) == 1);
        await().atMost(Duration.ofSeconds(10)).until(() -> count(NEVER) == 0);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("message-start")
                        .count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("message-start")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void aCorrelationValueOverTheStringVariableLimitIsPoison() {
        String longKey = "k".repeat(LIMIT + 1);
        var waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", Variables.putValue("orderId", longKey));
        try (LogCapture log = LogCapture.ofConnector()) {
            AzuriteSupport.admin(BIGKEY).sendMessage("{\"orderId\":\"" + longKey + "\"}");
            await().atMost(Duration.ofSeconds(30)).until(() -> count(BIGKEY_POISON) == 1);
            assertThat(log.has(ch.qos.logback.classic.Level.ERROR, "correlation key 'orderId'"))
                    .isTrue();
            assertThat(log.text()).doesNotContain(longKey);
        }
        // the waiting instance was not touched
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isEqualTo(1);
    }
}
