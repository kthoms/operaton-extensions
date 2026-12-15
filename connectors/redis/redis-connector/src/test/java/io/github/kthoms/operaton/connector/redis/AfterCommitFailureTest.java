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
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureMode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A server that cannot be reached: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILURES = new CopyOnWriteArrayList<>();

    static final RedisConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static RedisConnectorPlugin unreachable() {
        RedisConnectorPlugin plugin = new RedisConnectorPlugin();
        plugin.setConnections(Map.of(
                "main",
                RedisConnectionConfig.builder("main")
                        .host("localhost")
                        .port(1)
                        .connectTimeout(Duration.ofMillis(500))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((description, failure) -> FAILURES.add(description));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/xadd.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "xadd", Variables.putValue("stream", "lost").putValue("orderId", "o-1"));

        // the XADD runs on the sender threads: the command returned before it failed
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(FAILURES)
                        .singleElement()
                        .asString()
                        .contains("XADD to stream 'lost' on connection 'main'"));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/get-delegate.bpmn")
    void immediateOperationsFailTheTaskWithTheConnectionNamed() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("get-delegate", Variables.putValue("key", "k")))
                .hasStackTraceContaining("Redis connection 'main' (localhost:1, db 0)");
    }

    @Test
    void throwModeThrowsOnlyForACommandThatCannotBeQueued() {
        RuntimeException failure = new RedisOperationException("down", null);

        assertThatThrownBy(() -> DeliveryFailureMode.THROW.handler().onRejected("XADD to stream 's'", failure))
                .isSameAs(failure);
        // a command that fails on a sender thread is only logged: nobody is waiting for it
        DeliveryFailureMode.THROW.handler().onFailure("XADD to stream 's'", failure);
        DeliveryFailureMode.LOG.handler().onRejected("XADD to stream 's'", failure);
    }
}
