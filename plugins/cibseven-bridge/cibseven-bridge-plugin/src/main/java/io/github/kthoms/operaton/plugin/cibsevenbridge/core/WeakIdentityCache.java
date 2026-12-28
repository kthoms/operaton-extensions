/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * A cache whose keys are held weakly and compared by identity ({@code ==}, {@link System#identityHashCode}), and
 * whose values are held through {@link WeakReference}.
 *
 * <p>The value (a facade) references its key (the target) strongly, the cache references the value weakly: a value
 * lives as long as someone holds it, and a key can be collected once nobody holds it or its value. Entries of
 * collected keys are purged from a {@link ReferenceQueue} on every access.
 *
 * @param <K> key type
 * @param <V> value type
 */
final class WeakIdentityCache<K, V> {

    private final ConcurrentHashMap<Key<K>, WeakReference<V>> map = new ConcurrentHashMap<>();
    private final ReferenceQueue<K> queue = new ReferenceQueue<>();

    /**
     * Returns the live value of {@code key}, creating it with {@code factory} when there is none. Under concurrency
     * every caller gets the same value for a live key; the factory may run more than once, only one result wins.
     */
    V computeIfAbsent(K key, Function<K, V> factory) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(factory, "factory");
        purge();
        V existing = live(map.get(new Key<>(key, null)));
        if (existing != null) {
            return existing;
        }
        // the factory runs outside the map so it may itself use other caches
        V created = Objects.requireNonNull(factory.apply(key), "factory returned null");
        Object[] winner = new Object[1];
        map.compute(new Key<>(key, queue), (k, old) -> {
            V current = live(old);
            if (current != null) {
                winner[0] = current;
                return old;
            }
            winner[0] = created;
            return new WeakReference<>(created);
        });
        @SuppressWarnings("unchecked")
        V result = (V) winner[0];
        return result;
    }

    /** Number of entries not yet purged; for tests. */
    int size() {
        purge();
        return map.size();
    }

    private static <V> V live(WeakReference<V> ref) {
        return ref == null ? null : ref.get();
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
