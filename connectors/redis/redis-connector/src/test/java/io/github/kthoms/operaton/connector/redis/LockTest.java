/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.operation.LockNotAcquiredException;
import io.github.kthoms.operaton.connector.redis.operation.LockNotHeldException;
import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** The distributed lock: mutual exclusion, lease, owner-only release. */
class LockTest {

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
    void acquireHoldsTheKeyWithALeaseAndReleaseDeletesIt() {
        String key = RedisServer.key("lock");

        Map<String, Object> acquired = run("operation", "LOCK", "key", key, "leaseSeconds", 30);

        assertThat(acquired).containsEntry("acquired", true);
        String token = (String) acquired.get("token");
        assertThat(token).isNotBlank();
        assertThat(RedisServer.redis().get(key)).isEqualTo(token);
        assertThat(RedisServer.redis().ttl(key)).isBetween(25L, 30L);

        assertThat(run("operation", "UNLOCK", "deliveryMode", "IMMEDIATE", "key", key, "token", token))
                .containsEntry("released", true);
        assertThat(RedisServer.redis().exists(key)).isZero();
    }

    @Test
    void aHeldLockFailsTheSecondAcquirerLoudly() {
        String key = RedisServer.key("lock");
        run("operation", "LOCK", "key", key, "leaseSeconds", 30);

        assertThatThrownBy(() -> run("operation", "LOCK", "key", key, "leaseSeconds", 30))
                .isInstanceOf(LockNotAcquiredException.class)
                .hasMessageContaining("is held by someone else");
    }

    @Test
    void aHeldLockCanBeReportedInsteadOfThrown() {
        String key = RedisServer.key("lock");
        run("operation", "LOCK", "key", key, "leaseSeconds", 30);

        Map<String, Object> second =
                run("operation", "LOCK", "key", key, "leaseSeconds", 30, "failIfNotAcquired", false);

        assertThat(second).containsEntry("acquired", false).containsEntry("token", null);
    }

    @Test
    void aWaitingAcquirerGetsTheLockWhenItIsReleased() throws Exception {
        String key = RedisServer.key("lock");
        String token = (String)
                run("operation", "LOCK", "key", key, "leaseSeconds", 30).get("token");

        CompletableFuture<Map<String, Object>> waiting = CompletableFuture.supplyAsync(
                () -> run("operation", "LOCK", "key", key, "leaseSeconds", 30, "waitSeconds", 10));
        // the acquirer has tried and is still waiting: the lock key still holds the first token
        org.awaitility.Awaitility.await()
                .during(java.time.Duration.ofMillis(300))
                .atMost(java.time.Duration.ofSeconds(5))
                .until(() ->
                        !waiting.isDone() && token.equals(RedisServer.redis().get(key)));
        run("operation", "UNLOCK", "deliveryMode", "IMMEDIATE", "key", key, "token", token);

        assertThat(waiting.get(5, TimeUnit.SECONDS)).containsEntry("acquired", true);
    }

    @Test
    void theLeaseFreesALockWhoseHolderDied() {
        String key = RedisServer.key("lock");
        run("operation", "LOCK", "key", key, "leaseSeconds", 1);

        Map<String, Object> second = run("operation", "LOCK", "key", key, "leaseSeconds", 30, "waitSeconds", 5);

        assertThat(second).containsEntry("acquired", true);
    }

    @Test
    void onlyTheOwnerReleases() {
        String key = RedisServer.key("lock");
        String token = (String)
                run("operation", "LOCK", "key", key, "leaseSeconds", 30).get("token");

        assertThatThrownBy(() ->
                        run("operation", "UNLOCK", "deliveryMode", "IMMEDIATE", "key", key, "token", "someone-else"))
                .isInstanceOf(LockNotHeldException.class)
                .hasMessageContaining("ran longer than the lease");
        assertThat(RedisServer.redis().get(key)).isEqualTo(token);
        assertThat(run(
                        "operation",
                        "UNLOCK",
                        "deliveryMode",
                        "IMMEDIATE",
                        "key",
                        key,
                        "token",
                        "someone-else",
                        "failIfNotHeld",
                        false))
                .containsEntry("released", false);
        assertThat(RedisServer.redis().get(key)).isEqualTo(token);
    }

    @Test
    void releaseAfterTheLeaseExpiredFailsLoudlyAndDoesNotTouchANewHolder() {
        String key = RedisServer.key("lock");
        String first =
                (String) run("operation", "LOCK", "key", key, "leaseSeconds", 1).get("token");
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(10))
                .until(() -> RedisServer.redis().exists(key) == 0);
        String second = (String)
                run("operation", "LOCK", "key", key, "leaseSeconds", 30).get("token");

        assertThatThrownBy(() -> run("operation", "UNLOCK", "deliveryMode", "IMMEDIATE", "key", key, "token", first))
                .isInstanceOf(LockNotHeldException.class);
        assertThat(RedisServer.redis().get(key)).isEqualTo(second);
    }

    @Test
    void aGivenTokenIsUsedAsTheOwner() {
        String key = RedisServer.key("lock");

        Map<String, Object> acquired = run("operation", "LOCK", "key", key, "leaseSeconds", 30, "token", "my-token");

        assertThat(acquired).containsEntry("token", "my-token");
        assertThat(RedisServer.redis().get(key)).isEqualTo("my-token");
    }

    @Test
    void lockIsReentrantForTheSameTokenAndRenewsTheLease() {
        String key = RedisServer.key("lock");
        run("operation", "LOCK", "key", key, "leaseSeconds", 5, "token", "owner-1");
        assertThat(RedisServer.redis().ttl(key)).isBetween(1L, 5L);

        // the retry of a job whose transaction rolled back after the LOCK acquires the lock it already holds
        Map<String, Object> again = run("operation", "LOCK", "key", key, "leaseSeconds", 30, "token", "owner-1");

        assertThat(again).containsEntry("acquired", true).containsEntry("token", "owner-1");
        assertThat(RedisServer.redis().get(key)).isEqualTo("owner-1");
        assertThat(RedisServer.redis().ttl(key)).isBetween(25L, 30L);
        assertThatThrownBy(() -> run("operation", "LOCK", "key", key, "leaseSeconds", 30, "token", "owner-2"))
                .isInstanceOf(LockNotAcquiredException.class);
        assertThat(RedisServer.redis().get(key)).isEqualTo("owner-1");
    }

    @Test
    void waitSecondsAboveTheCapIsRejectedWithTheParameterName() {
        assertThatThrownBy(() ->
                        run("operation", "LOCK", "key", RedisServer.key("lock"), "leaseSeconds", 30, "waitSeconds", 61))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parameter 'waitSeconds' must be between 0 and 60, got 61");
        assertThatThrownBy(() ->
                        run("operation", "LOCK", "key", RedisServer.key("lock"), "leaseSeconds", 30, "waitSeconds", -1))
                .hasMessageContaining("parameter 'waitSeconds' must be between 0 and 60");
    }

    @Test
    void unlockOutsideAnEngineCommandNeedsImmediateBecauseItDefaultsToAfterCommit() {
        String key = RedisServer.key("lock");
        run("operation", "LOCK", "key", key, "leaseSeconds", 30, "token", "t");

        assertThatThrownBy(() -> RedisAction.execute(
                        CONNECTIONS, new HashMap<>(Map.of("operation", "UNLOCK", "key", key, "token", "t")), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("after commit: no engine command is active");
        assertThat(RedisServer.redis().get(key)).isEqualTo("t");
    }

    @Test
    void aLockWithoutALeaseIsRejected() {
        assertThatThrownBy(() -> run("operation", "LOCK", "key", RedisServer.key("lock")))
                .hasMessageContaining("'leaseSeconds' is required and must be positive");
        assertThatThrownBy(
                        () -> run("operation", "UNLOCK", "deliveryMode", "IMMEDIATE", "key", RedisServer.key("lock")))
                .hasMessageContaining("parameter 'token' is required");
    }
}
