/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.connection.RedisOperationException;
import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** Every operation against a real Redis, with the exact outputs. */
class OperationsTest {

    static final RedisConnections CONNECTIONS = RedisServer.connections();

    @AfterAll
    static void close() {
        CONNECTIONS.close();
    }

    static Map<String, Object> run(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return RedisAction.execute(CONNECTIONS, parameters, null);
    }

    @Test
    void setAndGetWithTtl() {
        String key = RedisServer.key("kv");

        Map<String, Object> set = run("operation", "SET", "key", key, "value", "hello", "ttlSeconds", 100);
        Map<String, Object> get = run("operation", "get", "key", key);

        assertThat(set).containsEntry("applied", true).containsEntry("connection", "main");
        assertThat(get).containsEntry("value", "hello").containsEntry("found", true);
        assertThat(RedisServer.redis().ttl(key)).isBetween(90L, 100L);
    }

    @Test
    void getOfMissingKeyIsNotFound() {
        Map<String, Object> get = run("operation", "GET", "key", RedisServer.key("missing"));

        assertThat(get).containsEntry("found", false).containsEntry("value", null);
    }

    @Test
    void setOnlyIfAbsentDoesNotOverwrite() {
        String key = RedisServer.key("nx");
        run("operation", "SET", "key", key, "value", "first");

        Map<String, Object> second = run("operation", "SET", "key", key, "value", "second", "onlyIfAbsent", true);

        assertThat(second).containsEntry("applied", false);
        assertThat(RedisServer.redis().get(key)).isEqualTo("first");
    }

    @Test
    void setOnlyIfPresentNeedsTheKey() {
        String key = RedisServer.key("xx");

        Map<String, Object> missing = run("operation", "SET", "key", key, "value", "v", "onlyIfPresent", "true");

        assertThat(missing).containsEntry("applied", false);
        assertThat(RedisServer.redis().exists(key)).isZero();
    }

    @Test
    void mapValuesAreWrittenAsJson() {
        String key = RedisServer.key("json");

        run("operation", "SET", "key", key, "value", Map.of("a", 1));

        assertThat(RedisServer.redis().get(key)).isEqualTo("{\"a\":1}");
    }

    @Test
    void deleteReportsTheCount() {
        String key = RedisServer.key("del");
        run("operation", "SET", "key", key, "value", "x");

        assertThat(run("operation", "DELETE", "key", key)).containsEntry("deleted", 1L);
        assertThat(run("operation", "DELETE", "key", key)).containsEntry("deleted", 0L);
    }

    @Test
    void incrementCountsAndAcceptsNegativeAmounts() {
        String key = RedisServer.key("ctr");

        assertThat(run("operation", "INCREMENT", "key", key)).containsEntry("value", 1L);
        assertThat(run("operation", "INCREMENT", "key", key, "by", 5)).containsEntry("value", 6L);
        assertThat(run("operation", "INCREMENT", "key", key, "by", "-2")).containsEntry("value", 4L);
        assertThat(RedisServer.redis().ttl(key)).isEqualTo(-1L);
    }

    @Test
    void incrementStartsTheWindowOnceAndDoesNotExtendIt() throws InterruptedException {
        String key = RedisServer.key("window");

        run("operation", "INCREMENT", "key", key, "ttlSeconds", 100);
        long first = RedisServer.redis().pttl(key);
        Thread.sleep(300);
        Map<String, Object> second = run("operation", "INCREMENT", "key", key, "ttlSeconds", 100);
        long afterSecond = RedisServer.redis().pttl(key);

        assertThat(second).containsEntry("value", 2L);
        assertThat(first).isBetween(90_000L, 100_000L);
        assertThat(afterSecond).isLessThan(first); // the second increment did not restart the window
    }

    @Test
    void incrementOfANonNumberFailsLoudly() {
        String key = RedisServer.key("nan");
        run("operation", "SET", "key", key, "value", "abc");

        assertThatThrownBy(() -> run("operation", "INCREMENT", "key", key))
                .isInstanceOf(RedisOperationException.class)
                .hasMessageContaining("connection 'main'");
    }

    @Test
    void wrongTypeIsReportedWithTheConnection() {
        String key = RedisServer.key("wrongtype");
        run("operation", "LPUSH", "key", key, "value", "x");

        assertThatThrownBy(() -> run("operation", "GET", "key", key))
                .isInstanceOf(RedisOperationException.class)
                .hasMessageContaining("WRONGTYPE");
    }

    @Test
    void hashFieldsRoundTrip() {
        String key = RedisServer.key("hash");

        Map<String, Object> created =
                run("operation", "HSET", "key", key, "fields", Map.of("a", "1", "b", 2), "ttlSeconds", 100);
        Map<String, Object> single = run("operation", "HSET", "key", key, "field", "c", "value", "3");

        assertThat(created).containsEntry("created", 2L);
        assertThat(single).containsEntry("created", 1L);
        assertThat(run("operation", "HGET", "key", key, "field", "b"))
                .containsEntry("value", "2")
                .containsEntry("found", true);
        assertThat(run("operation", "HGET", "key", key, "field", "zz")).containsEntry("found", false);
        assertThat(run("operation", "HGETALL", "key", key))
                .containsEntry("value", Map.of("a", "1", "b", "2", "c", "3"))
                .containsEntry("found", true);
        assertThat(RedisServer.redis().ttl(key)).isPositive();
        assertThat(run("operation", "HGETALL", "key", RedisServer.key("nohash")))
                .containsEntry("found", false);
    }

    @Test
    void listPushAndPopKeepTheirEnds() {
        String key = RedisServer.key("list");

        assertThat(run("operation", "RPUSH", "key", key, "values", List.of("a", "b", "c")))
                .containsEntry("length", 3L);
        assertThat(run("operation", "LPUSH", "key", key, "value", "z")).containsEntry("length", 4L);

        assertThat(run("operation", "LPOP", "key", key)).containsEntry("value", "z");
        assertThat(run("operation", "RPOP", "key", key)).containsEntry("value", "c");
        assertThat(RedisServer.redis().lrange(key, 0, -1)).containsExactly("a", "b");
        run("operation", "DELETE", "key", key);
        assertThat(run("operation", "LPOP", "key", key)).containsEntry("found", false);
    }

    @Test
    void immediatePublishReportsTheReceivers() {
        assertThat(run(
                        "operation",
                        "PUBLISH",
                        "channel",
                        RedisServer.key("ch"),
                        "value",
                        "m",
                        "deliveryMode",
                        "IMMEDIATE"))
                .containsEntry("receivers", 0L)
                .containsEntry("deliveryMode", "IMMEDIATE");
    }

    @Test
    void immediateXaddReturnsTheEntryIdAndWritesTheFields() {
        String stream = RedisServer.key("stream");

        Map<String, Object> result = run(
                "operation",
                "XADD",
                "key",
                stream,
                "fields",
                Map.of("orderId", "o-1", "n", 3),
                "deliveryMode",
                "immediate");

        assertThat(result.get("id")).asString().matches("\\d+-\\d+");
        var entries = RedisServer.redis().xrange(stream, io.lettuce.core.Range.create("-", "+"));
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getBody()).isEqualTo(Map.of("orderId", "o-1", "n", "3"));
    }

    @Test
    void xaddOfASingleValueUsesThePayloadField() {
        String stream = RedisServer.key("stream");

        run("operation", "XADD", "key", stream, "value", "text", "deliveryMode", "IMMEDIATE", "maxLength", 100);

        assertThat(RedisServer.redis()
                        .xrange(stream, io.lettuce.core.Range.create("-", "+"))
                        .get(0)
                        .getBody())
                .isEqualTo(Map.of("payload", "text"));
    }

    @Test
    void afterCommitOutsideAnEngineCommandFailsLoudly() {
        assertThatThrownBy(() -> run("operation", "XADD", "key", RedisServer.key("s"), "value", "x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no engine command is active");
    }

    @Test
    void invalidParametersAreRejectedWithTheParameterName() {
        assertThatThrownBy(() -> run()).hasMessageContaining("'operation' is required");
        assertThatThrownBy(() -> run("operation", "FLUSHALL")).hasMessageContaining("unknown operation 'FLUSHALL'");
        assertThatThrownBy(() -> run("operation", "GET")).hasMessageContaining("parameter 'key' is required");
        assertThatThrownBy(() -> run("operation", "SET", "key", "k"))
                .hasMessageContaining("parameter 'value' is required");
        assertThatThrownBy(() ->
                        run("operation", "SET", "key", "k", "value", "v", "onlyIfAbsent", true, "onlyIfPresent", true))
                .hasMessageContaining("exclude each other");
        assertThatThrownBy(() -> run("operation", "SET", "key", "k", "value", "v", "ttlSeconds", "soon"))
                .hasMessageContaining("'ttlSeconds' must be a whole number");
        assertThatThrownBy(() -> run("operation", "HSET", "key", "k", "fields", "notamap"))
                .hasMessageContaining("'fields' must be a map");
        assertThatThrownBy(() -> run("operation", "GET", "key", "k", "connection", "other"))
                .hasMessageContaining("unknown connection 'other'; configured: [main]");
        assertThatThrownBy(() -> run("operation", "XADD", "key", "k", "value", "v", "deliveryMode", "LATER"))
                .hasMessageContaining("must be AFTER_COMMIT or IMMEDIATE");
    }

    @Test
    void negativeTtlAndMaxLengthAreRejectedWithTheParameterName() {
        assertThatThrownBy(() -> run("operation", "SET", "key", "k", "value", "v", "ttlSeconds", -5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Redis: parameter 'ttlSeconds' must not be negative, got -5");
        assertThatThrownBy(() -> run("operation", "HSET", "key", "k", "field", "f", "value", "v", "ttlSeconds", -1))
                .hasMessage("Redis: parameter 'ttlSeconds' must not be negative, got -1");
        assertThatThrownBy(() -> run("operation", "INCREMENT", "key", "k", "ttlSeconds", -1))
                .hasMessage("Redis: parameter 'ttlSeconds' must not be negative, got -1");
        assertThatThrownBy(() -> run("operation", "XADD", "key", "s", "value", "v", "maxLength", -2))
                .hasMessage("Redis: parameter 'maxLength' must not be negative, got -2");
    }

    @Test
    void aFractionalNumberIsRejectedNotTruncatedAndAnIntegralOneIsAccepted() {
        assertThatThrownBy(() -> run("operation", "SET", "key", "k", "value", "v", "ttlSeconds", 1.9))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'ttlSeconds' must be a whole number, got '1.9'");
        String key = RedisServer.key("kv");

        run("operation", "SET", "key", key, "value", "v", "ttlSeconds", 100.0);

        assertThat(RedisServer.redis().ttl(key)).isBetween(90L, 100L);
    }

    @Test
    void anOverflowingTtlNamesTheParameter() {
        assertThatThrownBy(() -> run("operation", "INCREMENT", "key", "k", "ttlSeconds", Long.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Redis: parameter 'ttlSeconds' is too large, got " + Long.MAX_VALUE + " seconds");
    }

    @Test
    void hsetWithTtlWritesAllFieldsAndTheExpiryInOneStep() {
        String key = RedisServer.key("hash");

        Map<String, Object> first = run(
                "operation",
                "HSET",
                "key",
                key,
                "fields",
                new java.util.LinkedHashMap<>(Map.of("a", "1", "b", "2")),
                "ttlSeconds",
                100);
        Map<String, Object> second =
                run("operation", "HSET", "key", key, "fields", Map.of("a", "9", "c", "3"), "ttlSeconds", 200);

        assertThat(first).containsEntry("created", 2L);
        assertThat(second).containsEntry("created", 1L);
        assertThat(RedisServer.redis().hgetall(key))
                .containsExactlyInAnyOrderEntriesOf(Map.of("a", "9", "b", "2", "c", "3"));
        assertThat(RedisServer.redis().ttl(key)).isBetween(190L, 200L);
    }
}
