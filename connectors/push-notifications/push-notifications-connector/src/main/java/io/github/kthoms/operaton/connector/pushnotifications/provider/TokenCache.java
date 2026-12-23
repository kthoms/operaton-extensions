/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import io.github.kthoms.operaton.connector.pushnotifications.CallBudget;
import io.github.kthoms.operaton.connector.pushnotifications.PushSendException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * A credential token (an OAuth2 access token, an APNs provider token) that one thread at a time renews.
 *
 * <p>A reader that finds a usable token takes it without a lock. A reader that must renew waits for the lock only as
 * long as the call's remaining budget allows and then fails with a retryable {@link PushSendException}, so a stalled
 * renewal by another call can never hold a thread beyond {@code max-call-duration}. A caller whose token was rejected
 * by the provider passes it as {@code rejected}: when another call has renewed the token meanwhile, that one is used
 * instead of renewing again (several rejections at once cause one renewal, not one each).
 */
final class TokenCache {

    /** A token and the instant after which it must be renewed. */
    record Value(String token, Instant usableUntil) {}

    private final String provider;
    private final String description;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile Value current;

    /**
     * @param provider the provider id, for the exceptions
     * @param description what the token is, for the messages ("push provider 'x' (fcm) OAuth2 access token")
     */
    TokenCache(String provider, String description, Clock clock) {
        this.provider = provider;
        this.description = description;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * The usable token, renewed by {@code renew} (run under the lock) when there is none.
     *
     * @param rejected the token the provider just rejected, or {@code null}; it is never returned from the cache
     * @throws PushSendException when the lock was not free within the remaining budget, or the thread was interrupted
     */
    String get(String rejected, CallBudget budget, Supplier<Value> renew) {
        Value usable = usable(rejected);
        if (usable != null) {
            return usable.token();
        }
        boolean locked;
        try {
            locked = lock.tryLock(budget.remaining().toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PushSendException("Interrupted while waiting for the " + description, provider, true, e);
        }
        if (!locked) {
            throw new PushSendException(
                    "Timed out waiting for another call to renew the " + description
                            + " within the max-call-duration budget of this call",
                    provider,
                    -1,
                    true);
        }
        try {
            usable = usable(rejected);
            if (usable != null) {
                return usable.token();
            }
            Value renewed = renew.get();
            current = renewed;
            return renewed.token();
        } finally {
            lock.unlock();
        }
    }

    private Value usable(String rejected) {
        Value value = current;
        if (value == null || !clock.instant().isBefore(value.usableUntil())) {
            return null;
        }
        return value.token().equals(rejected) ? null : value;
    }
}
