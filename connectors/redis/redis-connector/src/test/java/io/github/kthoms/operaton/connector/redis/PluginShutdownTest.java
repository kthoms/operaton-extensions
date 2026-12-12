/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.redis.consumer.RedisStreamConsumer;
import io.github.kthoms.operaton.connector.redis.consumer.StreamSubscription;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that runs a Redis command: the plugin must hold
 * no lock while it waits for the handler, so the connections stay available to the other threads (and to the handler,
 * which needs them to finish) and closing ends as soon as the handler does, not after the shutdown timeout.
 */
class PluginShutdownTest {

    static final RedisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-set.bpmn")
    void closeWhileAHandlerRunsACommandKeepsTheConnectionsAvailableAndFinishesLongBeforeTheShutdownTimeout()
            throws Exception {
        BlockingDelegate.reset();
        String stream = RedisServer.key("shutdown-in");
        String key = RedisServer.key("shutdown-out");
        PLUGIN.setShutdownTimeoutMillis(60_000);
        PLUGIN.setSubscriptions(List.of(StreamSubscription.builder("shutdown").stream(stream)
                .startProcess("blocked-set")
                .variable("key", "const:" + key)
                .variable("value", "$.value")
                .pollTimeout(Duration.ofMillis(300))
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        RedisStreamConsumer consumer = PLUGIN.getConsumers().get(0);

        RedisServer.redis().xadd(stream, Map.of("value", "hello"));
        assertThat(BlockingDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is 60 s: a close that waits for the handler holding a lock would block these calls
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConsumers().isEmpty());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(PLUGIN.getConnections()).isNotNull();
            assertThat(PLUGIN.getDelegate()).isNotNull();
        });
        assertThat(closer.isAlive()).as("close() waits for the handler").isTrue();
        BlockingDelegate.release.countDown();
        closer.join(30_000);

        assertThat(closer.isAlive()).as("close() still waiting after 30 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(50));
        assertThat(consumer.isRunning()).isFalse();
        // a closed plugin never builds new connections
        assertThatThrownBy(PLUGIN::getConnections)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its command ran before the connections closed
        assertThat(RedisServer.redis().get(key)).isEqualTo("hello");
    }
}
