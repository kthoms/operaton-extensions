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
 * A Redis server that accepts connections and never answers (every command takes seconds to fail) with the
 * {@code THROW} mode: the committing thread never waits for it, a command that fails on a sender thread is only
 * logged, and only a command that cannot be queued is thrown to the caller of the committed command.
 */
@Deployment(resources = "bpmn/xadd.bpmn")
class AfterCommitOutageTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> HANDLER_THREW = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();

    static final RedisConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        HANGING.close();
    }

    private static RedisConnectorPlugin stalled() {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        plugin.setConnections(Map.of(
                "main",
                RedisConnectionConfig.builder("main")
                        .host("localhost")
                        .port(HANGING.port())
                        .connectTimeout(Duration.ofSeconds(1))
                        .commandTimeout(Duration.ofSeconds(2))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        DeliveryFailureHandler throwing = DeliveryFailureMode.THROW.handler();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(String description, RuntimeException failure) {
                FAILED.add(description);
                try {
                    throwing.onFailure(description, failure);
                } catch (RuntimeException e) {
                    HANDLER_THREW.add(description);
                    throw e;
                }
            }

            @Override
            public void onRejected(String description, RuntimeException failure) {
                REJECTED.add(description);
                throwing.onRejected(description, failure);
            }
        });
        return plugin;
    }

    /** The descriptions name the stream and the connection (with its address): match them by their start. */
    private static boolean reported(List<String> descriptions, String stream) {
        String prefix = "XADD to stream '" + stream + "' on connection 'main'";
        return descriptions.stream().anyMatch(d -> d.startsWith(prefix));
    }

    private static void start(RuntimeService runtime, String stream) {
        runtime.startProcessInstanceByKey(
                "xadd", stream, Variables.putValue("stream", stream).putValue("orderId", "o-1"));
    }

    @Test
    void theCommittingThreadDoesNotWaitForRedisAndASenderThreadFailureNeverFailsTheCommand() {
        RuntimeService runtime = engine.getRuntimeService();
        long begin = System.nanoTime();

        start(runtime, "down-one");

        // the command needs at least 2 s (the command timeout) to fail; the command that committed it returned before
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofMillis(1500));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("down-one")
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(60)).until(() -> reported(FAILED, "down-one"));
        // THROW did not make the failed command throw on its thread: nobody is waiting for it
        assertThat(HANDLER_THREW).isEmpty();
        assertThat(REJECTED).isEmpty();
    }

    @Test
    void aCommandThatCannotBeQueuedIsThrownToTheCallerAlthoughTheProcessCommitted() {
        RuntimeService runtime = engine.getRuntimeService();

        // one thread, a queue of one: the first command is running, the second waits, the third does not fit
        // the sender thread may still be finishing the command of the other test, so full-1 may sit in the queue for
        // a moment: wait until the sender took it (queue empty again, thread busy for seconds) before the next one,
        // or the queue of one rejects full-2 and the failure is thrown where the test expects none
        start(runtime, "full-1");
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConnections()
                        .get("main")
                        .dispatcher()
                        .queued()
                == 0);
        start(runtime, "full-2");
        assertThatThrownBy(() -> start(runtime, "full-3"))
                .isInstanceOf(RedisOperationException.class)
                .hasMessageContaining("full-3")
                .hasMessageContaining("queue is full or closed");

        assertThat(REJECTED).hasSize(1);
        assertThat(reported(REJECTED, "full-3")).isTrue();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("full-3")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(120)).until(() -> reported(FAILED, "full-1") && reported(FAILED, "full-2"));
        assertThat(reported(FAILED, "full-3")).isFalse();
        assertThat(HANDLER_THREW).isEmpty();
    }
}
