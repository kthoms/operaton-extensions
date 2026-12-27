/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The reservation that makes a duplicate check atomic. */
class SeenEventsTest {

    @Test
    void ofManyConcurrentReservationsOfOneIdExactlyOneWins() throws Exception {
        SeenEvents seen = new SeenEvents(100);
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return seen.reserve("m:same");
                }));
            }
            go.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                if (result.get(10, TimeUnit.SECONDS)) {
                    winners++;
                }
            }
            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aReleasedReservationCanBeTakenAgainAndAKeptOneCannot() {
        SeenEvents seen = new SeenEvents(100);

        assertThat(seen.reserve("m:1")).isTrue();
        assertThat(seen.reserve("m:1")).isFalse();
        seen.release("m:1");
        assertThat(seen.reserve("m:1")).isTrue();
        assertThat(seen.reserve("m:1")).isFalse();
        assertThat(seen.reserve("m:2")).isTrue();
    }

    @Test
    void theOldestIdIsForgottenFirstAtTheCapacity() {
        SeenEvents seen = new SeenEvents(2);

        assertThat(seen.reserve("a")).isTrue();
        assertThat(seen.reserve("b")).isTrue();
        assertThat(seen.reserve("c")).isTrue(); // evicts a

        assertThat(seen.reserve("b")).isFalse();
        assertThat(seen.reserve("c")).isFalse();
        assertThat(seen.reserve("a")).isTrue();
    }
}
