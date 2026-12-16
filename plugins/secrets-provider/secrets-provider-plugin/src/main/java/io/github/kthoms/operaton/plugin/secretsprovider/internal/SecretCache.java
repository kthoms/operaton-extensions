/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.function.LongSupplier;

/**
 * Remembers resolved secrets for a time to live, at most {@value #MAX_ENTRIES} of them (the oldest is dropped
 * first). A zero TTL disables it. Only found values are cached: a missing secret is looked up again every time.
 *
 * <p>Thread-safe: every method is synchronized.
 */
public final class SecretCache {

    /** The most entries the cache holds. */
    public static final int MAX_ENTRIES = 10_000;

    private record Entry(String value, long expiresAtNanos) {
        @Override
        public String toString() {
            return "Entry[***]";
        }
    }

    private final long ttlNanos;
    private final LongSupplier nanoClock;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    private long generation;

    /**
     * Creates the cache.
     *
     * @param ttl how long a value stays valid; zero disables the cache
     * @param nanoClock a monotonic clock ({@link System#nanoTime()} in production)
     */
    public SecretCache(Duration ttl, LongSupplier nanoClock) {
        this.ttlNanos = ttl.toNanos();
        this.nanoClock = nanoClock;
    }

    /**
     * Returns a cached value.
     *
     * @param name the secret name
     * @return the value, or {@code null} when it is not cached or expired
     */
    public synchronized String get(String name) {
        Entry entry = entries.get(name);
        if (entry == null) {
            return null;
        }
        if (nanoClock.getAsLong() - entry.expiresAtNanos() >= 0) {
            entries.remove(name);
            return null;
        }
        return entry.value();
    }

    /**
     * The invalidation generation: it changes with every {@link #invalidate} and {@link #invalidateAll}. A lookup
     * reads it before asking the providers and passes it to {@link #put(String, String, long)}, so that a value read
     * before an invalidation is not cached after it.
     *
     * @return the generation
     */
    public synchronized long generation() {
        return generation;
    }

    /**
     * Caches a value.
     *
     * @param name the secret name
     * @param value the value
     */
    public synchronized void put(String name, String value) {
        put(name, value, generation);
    }

    /**
     * Caches a value unless the cache was invalidated since {@code readAtGeneration}.
     *
     * @param name the secret name
     * @param value the value
     * @param readAtGeneration {@link #generation()} before the value was read
     * @return whether the value was cached
     */
    public synchronized boolean put(String name, String value, long readAtGeneration) {
        if (ttlNanos <= 0 || readAtGeneration != generation) {
            return false;
        }
        long now = nanoClock.getAsLong();
        entries.remove(name);
        if (entries.size() >= MAX_ENTRIES) {
            entries.values().removeIf(entry -> now - entry.expiresAtNanos() >= 0);
            Iterator<String> oldest = entries.keySet().iterator();
            while (entries.size() >= MAX_ENTRIES && oldest.hasNext()) {
                oldest.next();
                oldest.remove();
            }
        }
        entries.put(name, new Entry(value, now + ttlNanos));
        return true;
    }

    /**
     * Drops one secret, so that the next use reads it from its provider again.
     *
     * @param name the secret name
     * @return whether it was cached
     */
    public synchronized boolean invalidate(String name) {
        generation++;
        return entries.remove(name) != null;
    }

    /** Drops every secret. */
    public synchronized void invalidateAll() {
        generation++;
        entries.clear();
    }

    /**
     * The number of entries, expired ones included until they are looked up or evicted.
     *
     * @return the size
     */
    public synchronized int size() {
        return entries.size();
    }
}
