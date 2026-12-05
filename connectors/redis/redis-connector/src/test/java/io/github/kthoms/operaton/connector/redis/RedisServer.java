/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** One real Redis server (redis:7) per test JVM, started on first use, plus a direct client to assert against. */
public final class RedisServer {

    public static final String IMAGE = "redis:7";

    private static final GenericContainer<?> CONTAINER = new GenericContainer<>(IMAGE)
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));

    private static RedisCommands<String, String> direct;

    static {
        CONTAINER.start();
    }

    private RedisServer() {}

    public static String host() {
        return CONTAINER.getHost();
    }

    public static int port() {
        return CONTAINER.getMappedPort(6379);
    }

    public static RedisConnectionConfig config(String name) {
        return RedisConnectionConfig.builder(name).host(host()).port(port()).build();
    }

    public static RedisConnections connections() {
        return new RedisConnections(Map.of("main", config("main")), null, DeliveryFailureHandler.logging());
    }

    /** A unique key (or stream, group, channel) name. */
    public static String key(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** A client of its own, for assertions: not the code under test. */
    public static synchronized RedisCommands<String, String> redis() {
        if (direct == null) {
            RedisClient client = RedisClient.create("redis://" + host() + ":" + port());
            direct = client.connect(StringCodec.UTF8).sync();
        }
        return direct;
    }
}
