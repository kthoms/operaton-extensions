/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisOperationException;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureMode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Three commands and a lock release in one transaction, {@code THROW}, a queue of one that is already taken by an
 * earlier command: the engine stops firing the listeners of a transaction at the first that throws, so every delivery
 * must be handled before the first failure is thrown. One command is queued, two are rejected and both reported, and
 * the {@code UNLOCK} that follows them in the transaction still runs (on a healthy connection).
 */
@Deployment(resources = {"bpmn/xadd.bpmn", "bpmn/xadd-three-unlock.bpmn"})
class AfterCommitBatchTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();

    static final RedisConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        HANGING.close();
    }

    private static RedisConnectorPlugin plugin() {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        plugin.setConnections(Map.of(
                "stalled",
                RedisConnectionConfig.builder("stalled")
                        .host("localhost")
                        .port(HANGING.port())
                        .connectTimeout(Duration.ofSeconds(1))
                        .commandTimeout(Duration.ofSeconds(2))
                        .build(),
                "real",
                RedisServer.config("real")));
        plugin.setDefaultConnection("stalled");
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        DeliveryFailureHandler throwing = DeliveryFailureMode.THROW.handler();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(String description, RuntimeException failure) {
                FAILED.add(description);
                throwing.onFailure(description, failure);
            }

            @Override
            public void onRejected(String description, RuntimeException failure) {
                REJECTED.add(description);
                throwing.onRejected(description, failure);
            }
        });
        return plugin;
    }

    private static boolean reported(List<String> descriptions, String stream) {
        String prefix = "XADD to stream '" + stream + "' on connection 'stalled'";
        return descriptions.stream().anyMatch(d -> d.startsWith(prefix));
    }

    @Test
    void everyDeliveryOfATransactionIsMadeBeforeTheFirstFailureIsThrown() {
        RuntimeService runtime = engine.getRuntimeService();
        String lockKey = RedisServer.key("lock");
        RedisServer.redis().set(lockKey, "owner-1");
        // the only sender thread is busy for seconds with this one
        runtime.startProcessInstanceByKey(
                "xadd", "busy", Variables.putValue("stream", "busy").putValue("orderId", "o"));
        await().atMost(Duration.ofSeconds(10)).until(() -> HANGING.accepted() > 0);

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "xadd-three-unlock",
                        "batch",
                        Variables.putValue("stream1", "b-1")
                                .putValue("stream2", "b-2")
                                .putValue("stream3", "b-3")
                                .putValue("lockKey", lockKey)
                                .putValue("lockToken", "owner-1")))
                .isInstanceOf(RedisOperationException.class)
                .hasMessageContaining("b-2")
                .hasMessageContaining("queue is full or closed")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessageContaining("b-3")));

        assertThat(REJECTED).hasSize(2);
        assertThat(reported(REJECTED, "b-2")).isTrue();
        assertThat(reported(REJECTED, "b-3")).isTrue();
        assertThat(RedisServer.redis().exists(lockKey))
                .as("the UNLOCK after the rejected commands still ran")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("batch")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        // the command that fitted is still run
        await().atMost(Duration.ofSeconds(120)).until(() -> reported(FAILED, "busy") && reported(FAILED, "b-1"));
        assertThat(reported(FAILED, "b-2") || reported(FAILED, "b-3")).isFalse();
    }
}
