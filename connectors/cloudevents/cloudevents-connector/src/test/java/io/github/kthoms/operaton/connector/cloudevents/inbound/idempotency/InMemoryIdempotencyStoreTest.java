/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InMemoryIdempotencyStoreTest {

    static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    private final MutableClock clock = new MutableClock();
    private final InMemoryIdempotencyStore store = new InMemoryIdempotencyStore(clock, 100);

    @Test
    void claimCompleteDuplicateExpire() {
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
        IdempotencyClaim inFlight = store.claim("r", "k", Duration.ofMinutes(5));
        assertThat(inFlight.acquired()).isFalse();
        assertThat(inFlight.result()).isNull();
        store.complete("r", "k", "inst-1", Duration.ofHours(1));
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).result()).isEqualTo("inst-1");
        assertThat(store.claim("other", "k", Duration.ofMinutes(5)).acquired()).isTrue();
        clock.now.set(clock.now.get().plus(Duration.ofHours(1)).plusMillis(1));
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
    }

    @Test
    void unfinishedClaimExpiresAndReleaseAllowsRetry() {
        store.claim("r", "k", Duration.ofMinutes(5));
        clock.now.set(clock.now.get().plus(Duration.ofMinutes(6)));
        IdempotencyClaim second = store.claim("r", "k", Duration.ofMinutes(5));
        assertThat(second.acquired()).isTrue();
        store.release("r", "k", second.token());
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
    }

    @Test
    void releaseFreesOnlyTheClaimItOwns() {
        IdempotencyStoreContract.assertReleaseIsOwnedAndNeverTouchesCompletedKeys(
                store, () -> clock.now.set(clock.now.get().plus(Duration.ofMinutes(6))));
    }

    @Test
    void capacityIsEnforcedLoudly() {
        for (int i = 0; i < 100; i++) {
            store.claim("r", "k" + i, Duration.ofHours(1));
        }
        assertThatThrownBy(() -> store.claim("r", "overflow", Duration.ofHours(1)))
                .isInstanceOf(IdempotencyStoreException.class)
                .hasMessageContaining("full");
        assertThat(store.size()).isEqualTo(100);
    }

    @Test
    void concurrentClaimsHaveExactlyOneWinner() throws Exception {
        IdempotencyStoreContract.assertSingleWinner(new InMemoryIdempotencyStore());
    }
}
