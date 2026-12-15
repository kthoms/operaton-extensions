/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.consumer.StreamSubscription;
import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks while it connects (a server that accepts connections and never answers the handshake)
 * must not block the connection lookup or a command through another connection of the same plugin.
 */
class PluginSlowStartTest {

    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final RedisConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static RedisConnectorPlugin plugin() {
        RedisConnectorPlugin plugin = EngineSupport.plugin();
        RedisConnectionConfig slow = RedisConnectionConfig.builder("slow")
                .host("localhost")
                .port(HANGING.port())
                .connectTimeout(Duration.ofSeconds(2))
                .commandTimeout(Duration.ofSeconds(5))
                .build();
        plugin.setConnections(Map.of("main", RedisServer.config("main"), "slow", slow));
        plugin.setDefaultConnection("main");
        plugin.setSubscriptions(List.of(StreamSubscription.builder("slow").stream("never-answers")
                .connection("slow")
                .startProcess("wait-task")
                .pollTimeout(Duration.ofSeconds(1))
                .build()));
        return plugin;
    }

    @Test
    void aCommandAndTheConnectionLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
        String key = RedisServer.key("slowstart");
        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        PLUGIN.startConsumers(engine.getProcessEngine());
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        starter.start();
        // the consumer is registered before it starts and the server accepted the connection: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> HANGING.accepted() > 0);
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(4), () -> {
            RedisAction.execute(
                    PLUGIN.getConnections(),
                    Map.of("operation", "SET", "key", key, "value", "v", "connection", "main"),
                    null);
        });
        assertThat(RedisServer.redis().get(key)).isEqualTo("v");
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the blocked start fail: it ends within the client's own timeouts
        HANGING.close();
        starter.join(60_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(RuntimeException.class);
        PLUGIN.close();
    }
}
