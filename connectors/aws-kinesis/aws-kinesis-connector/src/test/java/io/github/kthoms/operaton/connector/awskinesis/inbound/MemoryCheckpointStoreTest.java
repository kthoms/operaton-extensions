/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** The lease and checkpoint contract, on the memory store with a controlled clock. */
class MemoryCheckpointStoreTest {

    private static final Duration LEASE = Duration.ofSeconds(10);
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final MemoryCheckpointStore store = new MemoryCheckpointStore(now::get);

    @Test
    void aLeaseHeldByOneOwnerIsRefusedToAnother() {
        assertThat(store.tryAcquire("s#a", "n1", LEASE).acquired()).isTrue();
        assertThat(store.tryAcquire("s#a", "n2", LEASE).acquired()).isFalse();
        assertThat(store.tryAcquire("s#a", "n1", LEASE).acquired()).isTrue();
    }

    @Test
    void anExpiredLeaseCanBeTakenOverAndTheOldOwnerIsFenced() {
        store.tryAcquire("s#a", "n1", LEASE);
        now.addAndGet(LEASE.toMillis() + 1);

        assertThat(store.tryAcquire("s#a", "n2", LEASE).acquired()).isTrue();
        assertThat(store.renew("s#a", "n1", LEASE)).isFalse();
        assertThat(store.checkpoint("s#a", "n1", "42", LEASE)).isFalse();
        assertThat(store.read("s#a")).isNull();
    }

    @Test
    void theLeaseIsStillHeldAtItsLastMillisecondAndFreeOneAfter() {
        store.tryAcquire("s#a", "n1", LEASE);
        now.addAndGet(LEASE.toMillis());
        assertThat(store.tryAcquire("s#a", "n2", LEASE).acquired()).isFalse();
        now.addAndGet(1);
        assertThat(store.tryAcquire("s#a", "n2", LEASE).acquired()).isTrue();
    }

    @Test
    void aCheckpointSurvivesReleaseAndIsHandedToTheNextOwner() {
        store.tryAcquire("s#a", "n1", LEASE);
        assertThat(store.checkpoint("s#a", "n1", "42", LEASE)).isTrue();
        store.release("s#a", "n1");

        CheckpointStore.Acquisition next = store.tryAcquire("s#a", "n2", LEASE);
        assertThat(next.acquired()).isTrue();
        assertThat(next.checkpoint()).isEqualTo("42");
    }

    @Test
    void aNotOwnerCannotRelease() {
        store.tryAcquire("s#a", "n1", LEASE);
        store.release("s#a", "n2");
        assertThat(store.tryAcquire("s#a", "n2", LEASE).acquired()).isFalse();
    }

    @Test
    void aStartMarkerIsKeptAndHandedToTheNextOwnerUntilARecordCheckpointReplacesIt() {
        String marker = CheckpointStore.startMarker(java.time.Instant.ofEpochMilli(1_700_000_000_123L));
        store.tryAcquire("s#a", "n1", LEASE);
        assertThat(store.checkpoint("s#a", "n1", marker, LEASE)).isTrue();
        store.release("s#a", "n1");

        CheckpointStore.Acquisition next = store.tryAcquire("s#a", "n2", LEASE);
        assertThat(next.checkpoint()).isEqualTo(marker);
        assertThat(CheckpointStore.startOf(next.checkpoint()))
                .isEqualTo(java.time.Instant.ofEpochMilli(1_700_000_000_123L));
        assertThat(CheckpointStore.isSequenceNumber(next.checkpoint())).isFalse();

        assertThat(store.checkpoint("s#a", "n2", "49590338271490256608559692538361571095921575989136588898", LEASE))
                .isTrue();
        assertThat(CheckpointStore.startOf(store.read("s#a"))).isNull();
        assertThat(CheckpointStore.isSequenceNumber(store.read("s#a"))).isTrue();
    }

    @Test
    void aDamagedStartMarkerFailsLoudlyInsteadOfGuessingAPosition() {
        for (String damaged : new String[] {"AT_TIMESTAMP:", "AT_TIMESTAMP:12x", "AT_TIMESTAMP:1234567890123456789"}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> CheckpointStore.startOf(damaged))
                    .isInstanceOf(io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException.class)
                    .hasMessageContaining("damaged");
        }
        assertThat(CheckpointStore.startOf(null)).isNull();
        assertThat(CheckpointStore.startOf(CheckpointStore.SHARD_END)).isNull();
        assertThat(CheckpointStore.startOf("4711")).isNull();
        assertThat(CheckpointStore.isSequenceNumber(CheckpointStore.SHARD_END)).isFalse();
        assertThat(CheckpointStore.isSequenceNumber(null)).isFalse();
        assertThat(CheckpointStore.isSequenceNumber(CheckpointStore.START_AT_OLDEST))
                .isFalse();
        assertThat(CheckpointStore.startOf(CheckpointStore.START_AT_OLDEST)).isNull();
    }

    @Test
    void onlyTheCheckpointsThisConnectorWritesAreRecognised() {
        String[] known = {
            null,
            "0",
            "49590338271490256608559692538361571095921575989136588898",
            CheckpointStore.SHARD_END,
            CheckpointStore.START_AT_OLDEST,
            CheckpointStore.startMarker(java.time.Instant.ofEpochMilli(1_700_000_000_123L))
        };
        for (String value : known) {
            CheckpointStore.requireKnown(value);
        }
        String[] unknown = {
            "", "abc", " 4711", "4711 ", "-1", "LATEST", "shard_end", "4".repeat(130), "007", "AT_TIMESTAMP:x"
        };
        for (String value : unknown) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> CheckpointStore.requireKnown(value))
                    .as("checkpoint '%s'", value)
                    .isInstanceOf(io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException.class);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> CheckpointStore.requireKnown("secret-abc"))
                .hasMessageNotContaining("secret-abc");
    }
}
