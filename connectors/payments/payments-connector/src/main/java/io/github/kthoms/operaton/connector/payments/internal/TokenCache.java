/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Access tokens in memory, per key (a scope, a user), with one token call per key at a time (single flight). Not
 * API.
 *
 * <p>The token call runs outside the lock: a slow call for one key never blocks a job thread that needs another key
 * or a cached token. Threads that need the same key while its call runs wait for that call's result, bounded by
 * their own operation deadline, instead of sending a second call; a failure of that call fails them too, with an
 * exception of their own operation id and the owner's exception as its cause.
 *
 * <p>Thread-safe: the maps are guarded by this object.
 *
 * @param <K> the key type
 */
final class TokenCache<K> {

    /** A token and when it runs out. */
    record Token(String value, Instant expiry) {

        /** Never the token itself. */
        @Override
        public String toString() {
            return "Token[value=***, expiry=" + expiry + "]";
        }
    }

    private final Clock clock;
    private final long skewSeconds;
    private final Map<K, Token> tokens;
    private final Map<K, CompletableFuture<Token>> calls = new HashMap<>();

    /**
     * @param maxEntries the most tokens kept; the least recently used goes first
     * @param skewSeconds how long before its expiry a token counts as expired
     * @param clock the time source
     */
    TokenCache(int maxEntries, long skewSeconds, Clock clock) {
        this.clock = clock;
        this.skewSeconds = skewSeconds;
        this.tokens = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<K, Token> eldest) {
                return size() > maxEntries;
            }
        };
    }

    /**
     * The cached token of {@code key}, or the result of {@code fetch}, which runs at most once at a time per key.
     *
     * @throws PaymentsException when the token call (this thread's or the one waited for) fails, or the wait
     *     exceeds the operation's deadline
     */
    String get(Op op, K key, Supplier<Token> fetch) {
        CompletableFuture<Token> call;
        boolean owner = false;
        synchronized (this) {
            Token cached = tokens.get(key);
            if (cached != null && valid(cached, clock.instant())) {
                return cached.value();
            }
            call = calls.get(key);
            if (call == null) {
                call = new CompletableFuture<>();
                calls.put(key, call);
                owner = true;
            }
        }
        if (owner) {
            return fetch(key, fetch, call).value();
        }
        return await(op, call).value();
    }

    private Token fetch(K key, Supplier<Token> fetch, CompletableFuture<Token> call) {
        Token token;
        try {
            token = fetch.get();
        } catch (RuntimeException | Error e) {
            synchronized (this) {
                calls.remove(key);
            }
            call.completeExceptionally(e);
            throw e;
        }
        synchronized (this) {
            tokens.put(key, token);
            calls.remove(key);
        }
        call.complete(token);
        return token;
    }

    private static Token await(Op op, CompletableFuture<Token> call) {
        long nanos = op.deadline().remaining().toNanos();
        try {
            return call.get(nanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new PaymentsException(op.id() + ": the token call of a concurrent operation on this connection did"
                    + " not finish within this operation's max-operation-duration");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PaymentsException(op.id() + ": interrupted while waiting for a token", e);
        } catch (ExecutionException e) {
            // the same failure applies to this operation (same credentials, same provider answer), but it is reported
            // under this operation's own id, with the owner's exception as the cause: rethrowing the owner's object
            // would name the owner's operation in this operation's incident
            throw new PaymentsException(
                    op.id() + ": the token call of a concurrent operation on this connection failed", e.getCause());
        }
    }

    private boolean valid(Token token, Instant now) {
        return token.expiry().minusSeconds(skewSeconds).isAfter(now);
    }

    /** Drops the token of {@code key} if it is still {@code value} (a 401 proved it unusable). */
    synchronized void forget(K key, String value) {
        Token cached = tokens.get(key);
        if (cached != null && cached.value().equals(value)) {
            tokens.remove(key);
        }
    }
}
