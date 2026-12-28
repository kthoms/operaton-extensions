/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class WeakIdentityCacheTest {

    private static void fill(WeakIdentityCache<Object, Object> cache) {
        for (int i = 0; i < 50; i++) {
            Object key = new Object();
            cache.computeIfAbsent(key, k -> new Object[] {k});
        }
    }

    @Test
    void purgeRemovesStaleEntries() throws InterruptedException {
        WeakIdentityCache<Object, Object> cache = new WeakIdentityCache<>();
        fill(cache);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (cache.size() > 0 && System.nanoTime() < deadline) {
            System.gc();
            Thread.sleep(20);
        }

        assertThat(cache.size()).as("stale entries purged within 5 s").isZero();
    }

    @Test
    void liveKeyKeepsItsEntryAndIdentityComparesNotEquals() {
        WeakIdentityCache<Object, Object> cache = new WeakIdentityCache<>();
        String a = new String("same");
        String b = new String("same");

        Object va = cache.computeIfAbsent(a, k -> new Object());
        Object vb = cache.computeIfAbsent(b, k -> new Object());

        assertThat(va).isNotSameAs(vb);
        assertThat(cache.computeIfAbsent(a, k -> new Object())).isSameAs(va);
    }
}
