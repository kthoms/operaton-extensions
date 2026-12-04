/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The order process end to end: stream entry in, rate limit, cached customer lookup, lock, event out. */
@SpringBootTest
@Testcontainers
class OrderIntakeIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7").withExposedPorts(6379);

    static RedisClient client;
    static RedisCommands<String, String> commands;

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.redis.connections.main.host", redis::getHost);
        registry.add("operaton.extensions.connector.redis.connections.main.port", () -> redis.getMappedPort(6379));
    }

    @Autowired
    CustomerDirectory directory;

    private static synchronized RedisCommands<String, String> redis() {
        if (commands == null) {
            client = RedisClient.create("redis://" + redis.getHost() + ":" + redis.getMappedPort(6379));
            commands = client.connect(StringCodec.UTF8).sync();
        }
        return commands;
    }

    @AfterAll
    static void close() {
        if (client != null) {
            client.shutdown();
        }
    }

    private static String place(String customer, int amount) {
        String orderId = "o-" + UUID.randomUUID().toString().substring(0, 8);
        redis().xadd("orders", Map.of("orderId", orderId, "customer", customer, "amount", Integer.toString(amount)));
        return orderId;
    }

    private static Map<String, String> awaitEvent(String orderId) {
        Map<String, String>[] found = new Map[1];
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            List<StreamMessage<String, String>> events = redis().xrange("order-events", Range.create("-", "+"));
            found[0] = events.stream()
                    .map(StreamMessage::getBody)
                    .filter(body -> orderId.equals(body.get("orderId")))
                    .findFirst()
                    .orElse(null);
            return found[0] != null;
        });
        return found[0];
    }

    @Test
    void placedOrderIsConfirmedUnderTheCustomerLockAndTheCustomerIsCached() {
        String orderId = place("vip-alice", 250);

        Map<String, String> event = awaitEvent(orderId);

        assertThat(event).containsEntry("status", "confirmed");
        assertThat(redis().get("customer:vip-alice")).isEqualTo("gold");
        assertThat(redis().ttl("customer:vip-alice")).isBetween(250L, 300L);
        assertThat(redis().exists("lock:customer:vip-alice")).isZero();
        assertThat(redis().get("ratelimit:vip-alice")).isEqualTo("1");
    }

    @Test
    void secondOrderOfACustomerIsServedFromTheCache() {
        awaitEvent(place("carol", 10));
        int lookupsAfterFirst = directory.lookups();

        awaitEvent(place("carol", 20));

        assertThat(directory.lookups()).isEqualTo(lookupsAfterFirst);
        assertThat(redis().get("ratelimit:carol")).isEqualTo("2");
    }

    @Test
    void fourthOrderWithinTheWindowIsThrottled() {
        awaitEvent(place("dave", 1));
        awaitEvent(place("dave", 2));
        awaitEvent(place("dave", 3));

        String fourth = place("dave", 4);

        assertThat(awaitEvent(fourth)).containsEntry("status", "throttled");
        assertThat(redis().get("ratelimit:dave")).isEqualTo("4");
    }

    @Test
    void entryWithoutAnOrderIdGoesToTheDeadLetterStream() {
        String id = redis().xadd("orders", Map.of("customer", "erin"));

        await().atMost(Duration.ofSeconds(30)).until(() -> redis().xlen("orders.dlq") > 0);

        var dead = redis().xrange("orders.dlq", Range.create("-", "+")).stream()
                .map(StreamMessage::getBody)
                .filter(body -> id.equals(body.get("dlt-original-id")))
                .findFirst()
                .orElseThrow();
        assertThat(dead.get("dlt-reason")).contains("source '$.orderId' yields no value");
    }
}
