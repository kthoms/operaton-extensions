/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.inbound;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The ids of the events that were handled, bounded: the oldest is forgotten first. Meta delivers at least once and
 * repeats a delivery that was not answered with 200, so a handled event can arrive again. Thread-safe.
 */
final class SeenEvents {

    private final Map<String, Boolean> seen;

    SeenEvents(int capacity) {
        this.seen = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > capacity;
            }
        };
    }

    /**
     * Reserves an event id before the event is handled: the first caller gets {@code true}, every other caller (also a
     * concurrent one) {@code false} until the reservation is {@link #release released}. Atomic, so one event is handled
     * by one delivery only.
     */
    synchronized boolean reserve(String id) {
        return seen.putIfAbsent(id, Boolean.TRUE) == null;
    }

    /** Gives a reservation back, so that a redelivery of an event that could not be handled is handled. */
    synchronized void release(String id) {
        seen.remove(id);
    }
}
