/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps idempotency keys in memory for their time to live. Fast and dependency-free, but private to one JVM and lost on
 * restart: with several engine nodes behind one URL, or when a delivery must not be repeated after a restart, use
 * {@link JdbcIdempotencyStore}. Thread-safe.
 *
 * <p>Expired entries are removed while the store is used. The number of entries is capped; a claim beyond the cap fails
 * with {@link IdempotencyStoreException} rather than silently dropping protection.
 */
public final class InMemoryIdempotencyStore implements IdempotencyStore {

    /** The default maximum number of remembered keys. */
    public static final int DEFAULT_MAX_ENTRIES = 100_000;

    private static final int PURGE_EVERY = 256;

    /** {@code result} is {@code null} while the delivery is being processed; {@code token} identifies that claim. */
    private record Entry(String result, long expiresAtMillis, String token) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxEntries;
    private final AtomicInteger sincePurge = new AtomicInteger();
    private final AtomicLong tokens = new AtomicLong();

    /** A store with the system clock and {@link #DEFAULT_MAX_ENTRIES}. */
    public InMemoryIdempotencyStore() {
        this(Clock.systemUTC(), DEFAULT_MAX_ENTRIES);
    }

    /**
     * @param clock the time source
     * @param maxEntries how many keys may be remembered at most
     */
    public InMemoryIdempotencyStore(Clock clock, int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be at least 1");
        }
        this.clock = clock;
        this.maxEntries = maxEntries;
    }

    private static String compose(String route, String key) {
        return route + '\u0000' + key;
    }

    @Override
    public IdempotencyClaim claim(String route, String key, Duration processingTimeout) {
        long now = clock.millis();
        if (sincePurge.incrementAndGet() >= PURGE_EVERY) {
            sincePurge.set(0);
            purgeExpired();
        }
        String id = compose(route, key);
        Entry fresh = new Entry(null, now + processingTimeout.toMillis(), Long.toString(tokens.incrementAndGet()));
        Entry[] existing = new Entry[1];
        entries.compute(id, (k, current) -> {
            if (current != null && current.expiresAtMillis() > now) {
                existing[0] = current;
                return current;
            }
            return fresh;
        });
        if (existing[0] != null) {
            return IdempotencyClaim.duplicate(existing[0].result());
        }
        if (entries.size() > maxEntries) {
            purgeExpired();
            if (entries.size() > maxEntries) {
                entries.remove(id, fresh);
                throw new IdempotencyStoreException(
                        "the in-memory idempotency store is full (%d keys); use a shorter TTL or the JDBC store"
                                .formatted(maxEntries));
            }
        }
        return IdempotencyClaim.won(fresh.token());
    }

    @Override
    public void complete(String route, String key, String result, Duration ttl) {
        entries.put(
                compose(route, key), new Entry(result == null ? "" : result, clock.millis() + ttl.toMillis(), null));
    }

    @Override
    public void release(String route, String key, String token) {
        // only the unfinished claim this delivery owns: never a completed key, never another delivery's claim
        entries.computeIfPresent(
                compose(route, key),
                (k, current) -> current.result() == null && current.token().equals(token) ? null : current);
    }

    /** Removes the expired entries; also done automatically every few hundred claims. */
    public void purgeExpired() {
        long now = clock.millis();
        entries.values().removeIf(entry -> entry.expiresAtMillis() <= now);
    }

    /** The number of remembered keys, including expired ones not yet purged. */
    public int size() {
        return entries.size();
    }
}
