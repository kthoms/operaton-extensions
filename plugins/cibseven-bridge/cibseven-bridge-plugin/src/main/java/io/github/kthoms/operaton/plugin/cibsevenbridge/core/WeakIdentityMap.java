/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A map whose keys are held weakly and compared by identity ({@code ==}, {@link System#identityHashCode}), never by
 * {@code equals}: a key class that overrides {@code equals} (an exception with a value-based {@code equals}) still
 * matches only itself. The values are held strongly, so a value must not reference its key. Entries of collected keys
 * are purged from a {@link ReferenceQueue} on every access.
 *
 * @param <K> key type
 * @param <V> value type
 */
final class WeakIdentityMap<K, V> {

    private final ConcurrentHashMap<Key<K>, V> map = new ConcurrentHashMap<>();
    private final ReferenceQueue<K> queue = new ReferenceQueue<>();

    void put(K key, V value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        purge();
        map.put(new Key<>(key, queue), value);
    }

    /** The value stored for exactly this key object, or {@code null}. */
    V get(K key) {
        Objects.requireNonNull(key, "key");
        purge();
        return map.get(new Key<>(key, null));
    }

    /** Number of entries not yet purged; for tests. */
    int size() {
        purge();
        return map.size();
    }

    private void purge() {
        Object stale;
        while ((stale = queue.poll()) != null) {
            map.remove(stale);
        }
    }

    /** Weak key with identity semantics; a cleared key equals only itself, which lets the purge remove it. */
    private static final class Key<K> extends WeakReference<K> {
        private final int hash;

        Key(K referent, ReferenceQueue<K> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Key<?> other)) {
                return false;
            }
            K mine = get();
            return mine != null && mine == other.get();
        }
    }
}
