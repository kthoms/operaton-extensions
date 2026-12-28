/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.inbound;

import java.time.Clock;

/**
 * Bounds how many notifications of one connection are verified at the same moment and per minute. Mollie's and
 * PayPal's verification calls the provider's API with the connection's credentials, and the notification endpoint is
 * public, so without a bound an anonymous caller could use up the provider's rate limit of the credentials and the
 * servlet threads. A refused notification is answered {@code 503} by the caller, which is what makes a real provider
 * deliver it again. Thread-safe.
 */
final class NotificationGate {

    private static final long WINDOW_MILLIS = 60_000;

    private final Clock clock;
    private final int maxConcurrent;
    private final int maxPerMinute;
    private int running;
    private long windowStart;
    private int inWindow;
    private boolean refusedInWindow;

    NotificationGate(Clock clock, int maxConcurrent, int maxPerMinute) {
        this.clock = clock;
        this.maxConcurrent = maxConcurrent;
        this.maxPerMinute = maxPerMinute;
        this.windowStart = clock.millis();
    }

    /** What {@link #enter} decided. */
    enum Verdict {
        /** The verification may run; the caller must {@link #leave} afterwards. */
        ENTERED,
        /** Refused, and this is the first refusal of the window: worth a WARN. */
        REFUSED_FIRST,
        /** Refused, the window already logged it. */
        REFUSED
    }

    synchronized Verdict enter() {
        long now = clock.millis();
        if (now - windowStart >= WINDOW_MILLIS || now < windowStart) {
            windowStart = now;
            inWindow = 0;
            refusedInWindow = false;
        }
        if (running >= maxConcurrent || inWindow >= maxPerMinute) {
            boolean first = !refusedInWindow;
            refusedInWindow = true;
            return first ? Verdict.REFUSED_FIRST : Verdict.REFUSED;
        }
        running++;
        inWindow++;
        return Verdict.ENTERED;
    }

    synchronized void leave() {
        running--;
    }
}
