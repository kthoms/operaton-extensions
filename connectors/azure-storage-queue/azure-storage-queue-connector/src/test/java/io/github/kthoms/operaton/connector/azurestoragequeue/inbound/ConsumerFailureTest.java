/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueuePlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzuriteSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.EngineSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.LinkageDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.LogCapture;
import io.github.kthoms.operaton.connector.azurestoragequeue.SlowDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.StackOverflowDelegate;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** What the consumer does when a message cannot be handled normally: a slow batch, a linkage error, a rollback. */
class ConsumerFailureTest {

    static final String SLOW = AzuriteSupport.newQueueWithPoison();
    static final String LINKAGE = AzuriteSupport.newQueueWithPoison();
    static final String OVERFLOW = AzuriteSupport.newQueueWithPoison();
    static final String ROLLBACK = AzuriteSupport.newQueueWithPoison();
    static final String CONCURRENT = AzuriteSupport.newQueueWithPoison();

    static final AzureStorageQueuePlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureStorageQueuePlugin plugin() {
        AzureStorageQueuePlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        Duration fast = Duration.ofMillis(100);
        plugin.setSubscriptions(List.of(
                InboundSubscription.builder("slow")
                        .queue(SLOW)
                        .startProcess("slow-start")
                        .businessKey("$.k")
                        .variable("delivery", "dequeueCount")
                        .batchSize(3)
                        .visibilityTimeout(Duration.ofSeconds(2))
                        .maxDequeueCount(50)
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("linkage")
                        .queue(LINKAGE)
                        .startProcess("linkage-start")
                        .businessKey("$.k")
                        .variable("delivery", "dequeueCount")
                        .retryBackoff(Duration.ofMillis(300))
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("overflow")
                        .queue(OVERFLOW)
                        .startProcess("stack-overflow-start")
                        .businessKey("$.k")
                        .variable("delivery", "dequeueCount")
                        .retryBackoff(Duration.ofMillis(300))
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("rollback")
                        .queue(ROLLBACK)
                        .correlateMessage("work-done-fails")
                        .businessKey("$.k")
                        .retryBackoff(Duration.ofMillis(300))
                        .maxDequeueCount(1000)
                        .pollInterval(fast)
                        .build(),
                InboundSubscription.builder("concurrent")
                        .queue(CONCURRENT)
                        .startProcess("wait-task")
                        .businessKey("$.k")
                        .concurrency(3)
                        .batchSize(5)
                        .pollInterval(fast)
                        .build()));
        return plugin;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static long instances(String key) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(key)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/slow-start.bpmn")
    void aMessageThatWaitedTooLongInItsBatchIsReleasedAtOnceAndWarnedAbout() {
        SlowDelegate.sleepMillis = 1200;
        try (LogCapture log = LogCapture.ofConnector()) {
            // the first message keeps the poller busy, so that the next three arrive together in one batch
            AzuriteSupport.admin(SLOW).sendMessage("{\"k\":\"slow-0\"}");
            sleep(400);
            for (int i = 1; i < 4; i++) {
                AzuriteSupport.admin(SLOW).sendMessage("{\"k\":\"slow-" + i + "\"}");
            }
            await().atMost(Duration.ofSeconds(60))
                    .until(() ->
                            instances("slow-0") + instances("slow-1") + instances("slow-2") + instances("slow-3") == 4);
            // one instance per message: the released one was not handled twice
            assertThat(log.has(Level.WARN, "made visible again at once")).isTrue();
            assertThat(log.text()).doesNotContain("slow-");
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> AzuriteSupport.admin(SLOW).peekMessages(32, null, null).stream()
                                    .count()
                            == 0);
            // a released message was received again: its delivery counter shows it
            long redelivered = 0;
            for (int i = 0; i < 4; i++) {
                String id = engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("slow-" + i)
                        .singleResult()
                        .getId();
                if ((Long) engine.getRuntimeService().getVariable(id, "delivery") > 1) {
                    redelivered++;
                }
            }
            assertThat(redelivered).isGreaterThanOrEqualTo(1);
        } finally {
            SlowDelegate.sleepMillis = 0;
        }
    }

    @Test
    @Deployment(resources = "bpmn/linkage-start.bpmn")
    void aLinkageErrorIsLoggedWithItsStackAndTheMessageIsRetried() {
        LinkageDelegate.CALLS.set(0);
        try (LogCapture log = LogCapture.ofConnector()) {
            AzuriteSupport.admin(LINKAGE).sendMessage("{\"k\":\"linkage-1\"}");
            await().atMost(Duration.ofSeconds(30)).until(() -> instances("linkage-1") == 1);
            assertThat(log.has(Level.ERROR, "NoSuchMethodError")).isTrue();
            assertThat(log.text()).contains("at io.github.kthoms.operaton.connector.azurestoragequeue.LinkageDelegate");
            String id = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processInstanceBusinessKey("linkage-1")
                    .singleResult()
                    .getId();
            assertThat(engine.getRuntimeService().getVariable(id, "delivery")).isEqualTo(2L);
        }
    }

    @Test
    @Deployment(resources = "bpmn/stack-overflow-start.bpmn")
    void aStackOverflowOfADelegateIsLoggedAndThePollerKeepsPolling() {
        StackOverflowDelegate.CALLS.set(0);
        try (LogCapture log = LogCapture.ofConnector()) {
            AzuriteSupport.admin(OVERFLOW).sendMessage("{\"k\":\"overflow-1\"}");
            await().atMost(Duration.ofSeconds(30)).until(() -> instances("overflow-1") == 1);
            assertThat(log.has(Level.ERROR, "StackOverflowError")).isTrue();
            String id = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processInstanceBusinessKey("overflow-1")
                    .singleResult()
                    .getId();
            assertThat(engine.getRuntimeService().getVariable(id, "delivery")).isEqualTo(2L);
            // the polling thread survived: a later message is handled too
            AzuriteSupport.admin(OVERFLOW).sendMessage("{\"k\":\"overflow-2\"}");
            await().atMost(Duration.ofSeconds(30)).until(() -> instances("overflow-2") == 1);
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-message-fail.bpmn")
    void aRolledBackCorrelationKeepsTheMessageAndTheWaitingInstance() {
        engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message-fail", "roll-1", Variables.createVariables());
        AzuriteSupport.admin(ROLLBACK).sendMessage("{\"k\":\"roll-1\"}");
        // the process continues into a failing task: the correlation's transaction rolls back
        await().atMost(Duration.ofSeconds(30))
                .until(() -> AzuriteSupport.admin(ROLLBACK).peekMessages(1, null, null).stream()
                        .anyMatch(m -> m.getDequeueCount() >= 3));
        assertThat(instances("roll-1")).isEqualTo(1);
        assertThat(engine.getRuntimeService()
                        .createExecutionQuery()
                        .processInstanceBusinessKey("roll-1")
                        .activityId("wait")
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void threeConcurrentPollersStartEachMessageExactlyOnce() {
        int count = 30;
        for (int i = 0; i < count; i++) {
            AzuriteSupport.admin(CONCURRENT).sendMessage("{\"k\":\"conc-" + i + "\"}");
        }
        await().atMost(Duration.ofSeconds(60))
                .until(() -> engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processDefinitionKey("wait-task")
                                .count()
                        >= count);
        // wait for the queue to drain, then nothing was started twice
        await().atMost(Duration.ofSeconds(30))
                .until(() -> AzuriteSupport.admin(CONCURRENT).peekMessages(32, null, null).stream()
                                .count()
                        == 0);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("wait-task")
                        .count())
                .isEqualTo(count);
        for (int i = 0; i < count; i++) {
            assertThat(instances("conc-" + i)).as("conc-" + i).isEqualTo(1);
        }
    }
}
