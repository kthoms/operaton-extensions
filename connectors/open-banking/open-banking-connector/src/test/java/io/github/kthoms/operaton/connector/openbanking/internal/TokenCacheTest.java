/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class TokenCacheTest {

    private static Op op(String id) {
        return new Op(id, null, null, null, Deadline.after(Duration.ofSeconds(10)), null, Clock.systemUTC());
    }

    @Test
    void aWaitingOperationFailsWithItsOwnIdAndTheOwnersExceptionAsCause() throws Exception {
        TokenCache<String> cache = new TokenCache<>(4, 30);
        CountDownLatch ownerInFetch = new CountDownLatch(1);
        CountDownLatch releaseOwner = new CountDownLatch(1);
        OpenBankingException ownerFailure = new OpenBankingException("open-banking-accounts-list: token call failed");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> owner = pool.submit(() -> cache.get(op("open-banking-accounts-list"), "k", () -> {
                ownerInFetch.countDown();
                awaitLatch(releaseOwner);
                throw ownerFailure;
            }));
            assertThat(ownerInFetch.await(5, TimeUnit.SECONDS)).isTrue();
            AtomicReference<Thread> waiterThread = new AtomicReference<>();
            Future<?> waiter = pool.submit(() -> {
                waiterThread.set(Thread.currentThread());
                return cache.get(op("open-banking-balances-read"), "k", () -> {
                    throw new IllegalStateException("the waiter must not send a second token call");
                });
            });
            // the waiter is blocked on the owner's token call
            await().atMost(Duration.ofSeconds(5)).until(() -> {
                Thread thread = waiterThread.get();
                return thread != null
                        && (thread.getState() == Thread.State.WAITING
                                || thread.getState() == Thread.State.TIMED_WAITING);
            });
            releaseOwner.countDown();

            assertThatThrownBy(() -> owner.get(5, TimeUnit.SECONDS)).hasCause(ownerFailure);
            Throwable waiterFailure =
                    catchThrowable(() -> waiter.get(5, TimeUnit.SECONDS)).getCause();
            assertThat(waiterFailure)
                    .isNotSameAs(ownerFailure)
                    .isInstanceOf(OpenBankingException.class)
                    .hasCause(ownerFailure);
            assertThat(waiterFailure.getMessage())
                    .startsWith("open-banking-balances-read")
                    .doesNotContain("open-banking-accounts-list");
        } finally {
            releaseOwner.countDown();
            pool.shutdownNow();
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
