/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class WeakIdentityMapTest {

    @Test
    void keysAreComparedByIdentityNotByEquals() {
        WeakIdentityMap<Object, String> map = new WeakIdentityMap<>();
        String a = new String("same");
        String b = new String("same");

        map.put(a, "a");
        map.put(b, "b");

        assertThat(map.get(a)).isEqualTo("a");
        assertThat(map.get(b)).isEqualTo("b");
        assertThat(map.get(new String("same"))).isNull();
        assertThat(map.size()).isEqualTo(2);
    }

    @Test
    void entriesOfCollectedKeysArePurged() throws InterruptedException {
        WeakIdentityMap<Object, String> map = new WeakIdentityMap<>();
        for (int i = 0; i < 50; i++) {
            map.put(new Object(), "value");
        }

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (map.size() > 0 && System.nanoTime() < deadline) {
            System.gc();
            Thread.sleep(20);
        }

        assertThat(map.size()).as("stale entries purged within 5 s").isZero();
    }
}
