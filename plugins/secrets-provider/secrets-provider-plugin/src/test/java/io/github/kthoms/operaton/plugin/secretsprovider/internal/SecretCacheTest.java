/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SecretCacheTest {

    private final AtomicLong now = new AtomicLong(1_000);
    private final SecretCache cache = new SecretCache(Duration.ofSeconds(10), now::get);

    @Test
    void aValueIsValidUntilItsTtlHasPassed() {
        cache.put("crm/api-token", "v1");

        now.addAndGet(Duration.ofSeconds(10).toNanos() - 1);
        assertThat(cache.get("crm/api-token")).isEqualTo("v1");

        now.addAndGet(1); // exactly the TTL
        assertThat(cache.get("crm/api-token")).isNull();
        assertThat(cache.size()).isZero();
    }

    @Test
    void aZeroTtlDisablesTheCache() {
        SecretCache disabled = new SecretCache(Duration.ZERO, now::get);
        disabled.put("crm/api-token", "v1");
        assertThat(disabled.get("crm/api-token")).isNull();
        assertThat(disabled.size()).isZero();
    }

    @Test
    void invalidationDropsOneOrAllEntries() {
        cache.put("a/x", "1");
        cache.put("b/y", "2");

        assertThat(cache.invalidate("a/x")).isTrue();
        assertThat(cache.invalidate("a/x")).isFalse();
        assertThat(cache.get("a/x")).isNull();
        assertThat(cache.get("b/y")).isEqualTo("2");

        cache.invalidateAll();
        assertThat(cache.get("b/y")).isNull();
    }

    @Test
    void theOldestEntryIsDroppedWhenFull() {
        for (int i = 0; i < SecretCache.MAX_ENTRIES; i++) {
            cache.put("n/" + i, "v" + i);
        }
        assertThat(cache.size()).isEqualTo(SecretCache.MAX_ENTRIES);

        cache.put("n/new", "fresh");

        assertThat(cache.size()).isEqualTo(SecretCache.MAX_ENTRIES);
        assertThat(cache.get("n/0")).isNull();
        assertThat(cache.get("n/1")).isEqualTo("v1");
        assertThat(cache.get("n/new")).isEqualTo("fresh");
    }

    @Test
    void expiredEntriesAreDroppedBeforeLiveOnesWhenFull() {
        cache.put("old/a", "a");
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        for (int i = 1; i < SecretCache.MAX_ENTRIES; i++) {
            cache.put("n/" + i, "v" + i);
        }
        now.addAndGet(Duration.ofSeconds(5).toNanos()); // "old/a" expired, the others live

        cache.put("n/new", "fresh");

        assertThat(cache.get("n/1")).isEqualTo("v1");
        assertThat(cache.get("n/new")).isEqualTo("fresh");
        assertThat(cache.size()).isEqualTo(SecretCache.MAX_ENTRIES);
    }

    @Test
    void toStringOfAnEntryHidesTheValue() {
        cache.put("crm/api-token", "very-secret-value");
        assertThat(cache.toString()).doesNotContain("very-secret-value");
    }

    @Test
    void aValueReadBeforeAnInvalidationIsNotCachedAfterIt() {
        long readAt = cache.generation();
        cache.invalidate("crm/api-token"); // a rotation while the lookup was in flight

        assertThat(cache.put("crm/api-token", "old-value", readAt)).isFalse();
        assertThat(cache.get("crm/api-token")).isNull();
        assertThat(cache.put("crm/api-token", "new-value", cache.generation())).isTrue();
        assertThat(cache.get("crm/api-token")).isEqualTo("new-value");
    }
}
