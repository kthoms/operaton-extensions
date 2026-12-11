/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The {@code update_id}s of one bot that were handled lately, and those being handled now, so that a redelivered update
 * (a webhook retry, a batch Telegram sends again after a restart that lost the offset) is dropped instead of started
 * twice. Bounded: the oldest ids are forgotten first. Held in memory: after a restart the memory is empty, which is why
 * delivery is at-least-once.
 *
 * <p>Thread-safe.
 */
final class SeenUpdates {

    private final int capacity;
    private final Set<Long> handled = new LinkedHashSet<>();
    private final Set<Long> inFlight = new HashSet<>();

    SeenUpdates(int capacity) {
        this.capacity = capacity;
    }

    /** Claims the update for handling; {@code false} when it was handled already or is being handled. */
    synchronized boolean begin(long updateId) {
        if (handled.contains(updateId) || inFlight.contains(updateId)) {
            return false;
        }
        inFlight.add(updateId);
        return true;
    }

    /** Records that handling succeeded. */
    synchronized void done(long updateId) {
        inFlight.remove(updateId);
        handled.add(updateId);
        Iterator<Long> oldest = handled.iterator();
        while (handled.size() > capacity && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
    }

    /** Releases the claim after a failure, so that a redelivery is handled. */
    synchronized void abort(long updateId) {
        inFlight.remove(updateId);
    }
}
