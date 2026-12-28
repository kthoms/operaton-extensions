/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * A {@link CheckpointStore} in the memory of this JVM: checkpoints are lost when the JVM stops and are not shared with
 * other nodes. The checkpoint (a sequence number, the end marker or a start marker) is kept as given. For tests and trials of a single node; configure {@code checkpoint-store=MEMORY} to use it. Thread-safe.
 */
public final class MemoryCheckpointStore implements CheckpointStore {

    private record Item(String owner, long expiresAt, String checkpoint) {}

    private final LongSupplier clock;
    private final Map<String, Item> items = new HashMap<>();

    /** A store that reads the time from the system clock. */
    public MemoryCheckpointStore() {
        this(System::currentTimeMillis);
    }

    /** @param clock the current time in epoch milliseconds */
    public MemoryCheckpointStore(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public void prepare() {
        // nothing to set up
    }

    @Override
    public synchronized Acquisition tryAcquire(String key, String owner, Duration leaseDuration) {
        long now = clock.getAsLong();
        Item item = items.get(key);
        if (item != null && !item.owner().equals(owner) && item.expiresAt() >= now) {
            return new Acquisition(false, null);
        }
        items.put(key, new Item(owner, now + leaseDuration.toMillis(), item == null ? null : item.checkpoint()));
        return new Acquisition(true, item == null ? null : item.checkpoint());
    }

    @Override
    public synchronized boolean renew(String key, String owner, Duration leaseDuration) {
        Item item = items.get(key);
        if (item == null || !item.owner().equals(owner)) {
            return false;
        }
        items.put(key, new Item(owner, clock.getAsLong() + leaseDuration.toMillis(), item.checkpoint()));
        return true;
    }

    @Override
    public synchronized boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration) {
        Item item = items.get(key);
        if (item == null || !item.owner().equals(owner)) {
            return false;
        }
        items.put(key, new Item(owner, clock.getAsLong() + leaseDuration.toMillis(), sequenceNumber));
        return true;
    }

    @Override
    public synchronized void release(String key, String owner) {
        Item item = items.get(key);
        if (item != null && item.owner().equals(owner)) {
            items.put(key, new Item(owner, 0, item.checkpoint()));
        }
    }

    @Override
    public synchronized String read(String key) {
        Item item = items.get(key);
        return item == null ? null : item.checkpoint();
    }
}
