/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.models.QueueMessageItem;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzuriteSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.EngineSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.FlakyDelegate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The consumers against a real queue service and a real engine: start, correlate, retry and the poison paths. */
class InboundEngineTest {

    /** A queue and the poison queue the subscription defaults to (a missing poison queue stops the consumer at start). */
    private static String withDefaultPoisonQueue() {
        String queue = AzuriteSupport.newQueue();
        AzuriteSupport.admin(queue + "-poison").create();
        return queue;
    }

    static final String START = withDefaultPoisonQueue();
    static final String CORRELATE = withDefaultPoisonQueue();
    static final String BY_MESSAGE = withDefaultPoisonQueue();
    static final String BAD = AzuriteSupport.newQueue();
    static final String BAD_POISON = AzuriteSupport.newQueue();
    static final String DROP = AzuriteSupport.newQueue();
    static final String RETRY = withDefaultPoisonQueue();
    static final String BROKEN = AzuriteSupport.newQueue();
    static final String BROKEN_POISON = AzuriteSupport.newQueue();
    static final String DEEP = AzuriteSupport.newQueue();
    static final String DEEP_POISON = AzuriteSupport.newQueue();
    static final String BIG = AzuriteSupport.newQueue();
    static final String BIG_POISON = AzuriteSupport.newQueue();

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        Duration fast = Duration.ofMillis(100);
        List<InboundSubscription> subscriptions = new ArrayList<>();
        subscriptions.add(InboundSubscription.builder("start")
                .queue(START)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("order", "$.orderId")
                .variable("payload", "body")
                .variable("delivery", "dequeueCount")
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("correlate")
                .queue(CORRELATE)
                .correlateMessage("work-done")
                .correlationKey("orderId", "$.orderId")
                .variable("result", "$.result")
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("by-message")
                .queue(BY_MESSAGE)
                .startByMessage("payment-received")
                .variable("amount", "$.amount")
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("bad")
                .queue(BAD)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .poisonQueue(BAD_POISON)
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("drop")
                .queue(DROP)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .onPoison(PoisonHandling.DROP)
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("retry")
                .queue(RETRY)
                .startProcess("flaky-start")
                .retryBackoff(Duration.ofMillis(500))
                .variable("delivery", "dequeueCount")
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("broken")
                .queue(BROKEN)
                .startProcess("no-such-process")
                .retryBackoff(Duration.ZERO)
                .maxDequeueCount(3)
                .poisonQueue(BROKEN_POISON)
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("deep")
                .queue(DEEP)
                .startProcess("wait-task")
                .businessKey("$.a")
                .maxJsonDepth(5)
                .poisonQueue(DEEP_POISON)
                .pollInterval(fast)
                .build());
        subscriptions.add(InboundSubscription.builder("big")
                .queue(BIG)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .poisonQueue(BIG_POISON)
                .pollInterval(fast)
                .build());
        plugin.setSubscriptions(subscriptions);
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static void send(String queue, String body) {
        AzuriteSupport.admin(queue).sendMessage(body);
    }

    private static long count(String queue) {
        return AzuriteSupport.admin(queue).peekMessages(32, null, null).stream().count();
    }

    private static List<QueueMessageItem> take(String queue) {
        QueueClient client = AzuriteSupport.admin(queue);
        return client.receiveMessages(32, Duration.ofSeconds(5), null, null).stream()
                .toList();
    }

    private static ProcessInstance instance(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .singleResult();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aMessageStartsAProcessWithMappedVariablesAndIsDeleted() {
        String body = "{\"orderId\":\"start-1\",\"amount\":12}";
        send(START, body);
        await().atMost(Duration.ofSeconds(20)).until(() -> instance("start-1") != null);
        String id = instance("start-1").getId();
        var runtime = engine.getRuntimeService();
        assertThat(runtime.getVariable(id, "order")).isEqualTo("start-1");
        assertThat(runtime.getVariable(id, "payload")).isEqualTo(body);
        assertThat(runtime.getVariable(id, "delivery")).isEqualTo(1L);
        await().atMost(Duration.ofSeconds(10)).until(() -> count(START) == 0);
    }

    @Test
    @Deployment(resources = {"bpmn/wait-message.bpmn"})
    void aMessageIsCorrelatedToAWaitingProcessByKey() {
        var instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "wait-message", org.operaton.bpm.engine.variable.Variables.putValue("orderId", "corr-1"));
        send(CORRELATE, "{\"orderId\":\"corr-1\",\"result\":\"ok\"}");
        await().atMost(Duration.ofSeconds(20))
                .until(() -> engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .count()
                        == 0);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("result")
                        .singleResult()
                        .getValue())
                .isEqualTo("ok");
        await().atMost(Duration.ofSeconds(10)).until(() -> count(CORRELATE) == 0);
    }

    @Test
    @Deployment(resources = "bpmn/message-start.bpmn")
    void aMessageStartsAProcessByItsStartMessage() {
        send(BY_MESSAGE, "{\"amount\":99}");
        await().atMost(Duration.ofSeconds(20))
                .until(() -> !engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("message-start")
                        .variableValueEquals("amount", 99L)
                        .list()
                        .isEmpty());
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aMessageWithoutTheMappedKeyIsPoisonAndMovedToThePoisonQueue() {
        String body = "{\"nothing\":\"here SECRET-PAYLOAD\"}";
        send(BAD, body);
        await().atMost(Duration.ofSeconds(20)).until(() -> count(BAD_POISON) == 1);
        assertThat(take(BAD_POISON).get(0).getMessageText()).isEqualTo(body);
        await().atMost(Duration.ofSeconds(10)).until(() -> count(BAD) == 0);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aPoisonMessageIsDroppedWhenConfiguredTo() {
        send(DROP, "not json at all");
        await().atMost(Duration.ofSeconds(20)).until(() -> count(DROP) == 0);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/flaky-start.bpmn")
    void aFailedEngineCallMakesTheMessageVisibleAgainAfterTheBackoff() {
        FlakyDelegate.CALLS.set(0);
        FlakyDelegate.failFirst = 1;
        send(RETRY, "retry me");
        await().atMost(Duration.ofSeconds(30))
                .until(() -> !engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("flaky-start")
                        .list()
                        .isEmpty());
        var started = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("flaky-start")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariable(started.getId(), "delivery"))
                .isEqualTo(2L);
        await().atMost(Duration.ofSeconds(10)).until(() -> count(RETRY) == 0);
    }

    @Test
    void aMessageThatKeepsFailingIsPoisonAfterMaxDequeueCount() {
        send(BROKEN, "never works");
        await().atMost(Duration.ofSeconds(30)).until(() -> count(BROKEN_POISON) == 1);
        assertThat(take(BROKEN_POISON).get(0).getMessageText()).isEqualTo("never works");
        await().atMost(Duration.ofSeconds(10)).until(() -> count(BROKEN) == 0);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void jsonNestingDeeperThanTheLimitIsPoisonAndNestingAtTheLimitPasses() {
        // the limit is 5 levels of objects: five pass, six are poison
        send(DEEP, "{\"a\":\"ok-1\",\"b\":{\"c\":{\"d\":{\"e\":{\"f\":1}}}}}");
        await().atMost(Duration.ofSeconds(20)).until(() -> instance("ok-1") != null);
        send(DEEP, "{\"a\":{\"b\":{\"c\":{\"d\":{\"e\":{\"f\":1}}}}}}");
        await().atMost(Duration.ofSeconds(20)).until(() -> count(DEEP_POISON) == 1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aBodyAtTheServicesLimitIsHandled() {
        int cap = AzuriteSupport.config().getMaxBodyBytes();
        String prefix = "{\"orderId\":\"big-1\",\"pad\":\"";
        String suffix = "\"}";
        String atCap = prefix + "a".repeat(cap - prefix.length() - suffix.length()) + suffix;
        assertThat(atCap.length()).isEqualTo(cap);
        send(BIG, atCap);
        await().atMost(Duration.ofSeconds(30)).until(() -> instance("big-1") != null);
        // one byte above the service limit cannot even be stored: the over-cap case is ConsumerBodyCapTest, on a
        // lowered
        // cap
        assertThat(count(BIG_POISON)).isZero();
    }
}
