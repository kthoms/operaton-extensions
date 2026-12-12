/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.redis.operation.LockNotAcquiredException;
import io.lettuce.core.Range;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The operations used from BPMN: connector, delegate, after-commit semantics, locking around a section. */
class ProcessTest {

    static final RedisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/set-get-connector.bpmn")
    void connectorTasksWriteAndReadWithOutputMappings() {
        String key = RedisServer.key("rate");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "set-get-connector", Variables.putValue("key", key).putValue("rate", "1.0842"));

        assertThat(RedisServer.redis().get(key)).isEqualTo("1.0842");
        assertThat(RedisServer.redis().ttl(key)).isBetween(50L, 60L);
        var history =
                engine.getHistoryService().createHistoricVariableInstanceQuery().processInstanceId(instance.getId());
        assertThat(history.variableName("stored").singleResult().getValue()).isEqualTo(true);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("fetched")
                        .singleResult()
                        .getValue())
                .isEqualTo("1.0842");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("found")
                        .singleResult()
                        .getValue())
                .isEqualTo(true);
    }

    @Test
    @Deployment(resources = "bpmn/get-delegate.bpmn")
    void delegateExposesTheOutputsAsPrefixedLocalVariables() {
        String key = RedisServer.key("delegate");
        RedisServer.redis().set(key, "from-redis");

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("get-delegate", Variables.putValue("key", key));

        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("fetched")
                        .singleResult()
                        .getValue())
                .isEqualTo("from-redis");
    }

    @Test
    @Deployment(resources = "bpmn/xadd.bpmn")
    void streamAppendHappensAfterCommitWithProcessFields() {
        String stream = RedisServer.key("events");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "xadd", "bk-1", Variables.putValue("stream", stream).putValue("orderId", "o-7"));

        // the XADD runs on the sender threads, after the command returned
        await().atMost(Duration.ofSeconds(30)).until(() -> RedisServer.redis().xlen(stream) == 1);
        var entries = RedisServer.redis().xrange(stream, Range.create("-", "+"));
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getBody())
                .containsEntry("orderId", "o-7")
                .containsEntry("status", "confirmed")
                .containsEntry("operaton-business-key", "bk-1")
                .containsEntry("operaton-process-instance-id", instance.getId())
                .containsEntry("operaton-activity-id", "send");
    }

    @Test
    @Deployment(resources = "bpmn/xadd-immediate.bpmn")
    void immediateStreamAppendMapsTheEntryId() {
        String stream = RedisServer.key("events");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "xadd-immediate", Variables.putValue("stream", stream).putValue("orderId", "o-8"));

        Object entryId = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("entryId")
                .singleResult()
                .getValue();
        assertThat(RedisServer.redis()
                        .xrange(stream, Range.create("-", "+"))
                        .get(0)
                        .getId())
                .isEqualTo(entryId);
    }

    @Test
    @Deployment(resources = "bpmn/xadd-then-fail.bpmn")
    void rolledBackProcessAppendsNothing() {
        String stream = RedisServer.key("events");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "xadd-then-fail",
                                Variables.putValue("stream", stream).putValue("orderId", "o-9")))
                .hasMessageContaining("boom");

        assertThat(RedisServer.redis().exists(stream)).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/locked-section.bpmn")
    void lockAroundASectionExcludesOtherInstancesUntilReleased() {
        String lockKey = RedisServer.key("lock");
        ProcessInstance first = engine.getRuntimeService()
                .startProcessInstanceByKey("locked-section", Variables.putValue("lockKey", lockKey));
        assertThat(RedisServer.redis().exists(lockKey)).isEqualTo(1L);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("locked-section", Variables.putValue("lockKey", lockKey)))
                .isInstanceOf(LockNotAcquiredException.class);

        Task section = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(first.getId())
                .singleResult();
        engine.getTaskService().complete(section.getId());
        assertThat(RedisServer.redis().exists(lockKey)).isZero();

        ProcessInstance second = engine.getRuntimeService()
                .startProcessInstanceByKey("locked-section", Variables.putValue("lockKey", lockKey));
        assertThat(second.isEnded()).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/get-delegate.bpmn")
    void connectorRejectsUnknownParameters() {
        var connector = org.operaton.connect.Connectors.getConnector("redis");
        var request = connector.createRequest();
        request.setRequestParameter("operation", "GET");
        request.setRequestParameter("kye", "typo");

        assertThatThrownBy(request::execute).hasMessageContaining("Unknown parameter 'kye' for connector 'redis'");
    }

    @Test
    @Deployment(resources = "bpmn/lock-retry.bpmn")
    void aRolledBackJobRetryAcquiresItsOwnLockAndTheUnlockWaitsForTheCommit() {
        FailOnceDelegate.reset();
        String lockKey = RedisServer.key("lock");
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("lock-retry", Variables.putValue("lockKey", lockKey));
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();

        // first run: LOCK and UNLOCK ran, then the delegate failed and the transaction rolled back
        assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                .hasMessageContaining("first call fails");
        // the lock is orphaned under the stable token (the process instance id); the UNLOCK never ran
        assertThat(RedisServer.redis().get(lockKey)).isEqualTo(instance.getId());

        // the retry takes the lock it already holds (a random token would fail with LockNotAcquiredException)
        engine.getManagementService().executeJob(jobId);

        assertThat(FailOnceDelegate.calls()).isEqualTo(2);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(RedisServer.redis().exists(lockKey)).isZero();
    }
}
