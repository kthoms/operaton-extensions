/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Behaviour every store must have. */
final class IdempotencyStoreContract {

    private IdempotencyStoreContract() {}

    static void assertSingleWinner(IdempotencyStore store) throws Exception {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Boolean> task = () -> {
                    start.await();
                    return store.claim("route", "same-key", Duration.ofMinutes(1))
                            .acquired();
                };
                results.add(pool.submit(task));
            }
            start.countDown();
            int winners = 0;
            for (Future<Boolean> f : results) {
                if (f.get()) {
                    winners++;
                }
            }
            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * A release frees only the unfinished claim its token names: not a claim that another delivery owns after the
     * first one expired, and never a completed key.
     *
     * @param expireClaims moves the store's clock past the processing timeout used below (one minute)
     */
    static void assertReleaseIsOwnedAndNeverTouchesCompletedKeys(IdempotencyStore store, Runnable expireClaims) {
        Duration timeout = Duration.ofMinutes(5);
        // delivery A is slow: its claim expires, delivery B (the sender's retry) claims the key
        IdempotencyClaim a = store.claim("route", "slow", timeout);
        assertThat(a.acquired()).isTrue();
        assertThat(a.token()).isNotBlank();
        expireClaims.run();
        IdempotencyClaim b = store.claim("route", "slow", timeout);
        assertThat(b.acquired()).isTrue();
        assertThat(b.token()).isNotEqualTo(a.token());

        // A fails late and releases: B's live claim must survive, so a third delivery is held back as in flight
        store.release("route", "slow", a.token());
        IdempotencyClaim third = store.claim("route", "slow", timeout);
        assertThat(third.acquired()).isFalse();
        assertThat(third.inFlight()).isTrue();

        // B completes; a late release with B's own token must not forget the completed key
        store.complete("route", "slow", "instance-1", Duration.ofHours(1));
        store.release("route", "slow", b.token());
        IdempotencyClaim afterRelease = store.claim("route", "slow", timeout);
        assertThat(afterRelease.acquired()).isFalse();
        assertThat(afterRelease.result()).isEqualTo("instance-1");

        // the owner's release frees its own unfinished claim
        IdempotencyClaim own = store.claim("route", "own", timeout);
        store.release("route", "own", own.token());
        assertThat(store.claim("route", "own", timeout).acquired()).isTrue();
    }
}
