/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;
import io.github.kthoms.operaton.connector.awskinesis.LocalStackSupport;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The DynamoDB store against LocalStack: the lease protocol that keeps two nodes off one shard. */
class DynamoDbCheckpointStoreTest {

    private static final Duration LEASE = Duration.ofSeconds(30);

    private final AtomicLong now = new AtomicLong(1_000_000);
    private DynamoDbCheckpointStore store;
    private String key;
    private String table;

    @BeforeEach
    void setUp() {
        LocalStackSupport.ensureStarted();
        table = LocalStackSupport.uniqueName("leases");
        store = new DynamoDbCheckpointStore(LocalStackSupport.dynamo(), table, true, now::get);
        store.prepare();
        key = "sub#stream#shardId-000000000000";
    }

    @Test
    void aSecondNodeCannotTakeALeaseThatIsStillValidAndTakesItOverAfterItExpired() {
        assertThat(store.tryAcquire(key, "node-a", LEASE).acquired()).isTrue();
        assertThat(store.tryAcquire(key, "node-b", LEASE).acquired()).isFalse();

        now.addAndGet(LEASE.toMillis() + 1);
        CheckpointStore.Acquisition taken = store.tryAcquire(key, "node-b", LEASE);

        assertThat(taken.acquired()).isTrue();
        // the former owner learns it at its next renewal and its next checkpoint
        assertThat(store.renew(key, "node-a", LEASE)).isFalse();
        assertThat(store.checkpoint(key, "node-a", "100", LEASE)).isFalse();
        assertThat(store.renew(key, "node-b", LEASE)).isTrue();
    }

    @Test
    void aCheckpointAttributeThatIsNotAStringFailsAndIsNeverReadAsNoCheckpoint() {
        store.tryAcquire(key, "node-a", LEASE);
        store.release(key, "node-a");
        // written by hand or by another tool as a number
        LocalStackSupport.dynamo()
                .updateItem(b -> b.tableName(table)
                        .key(Map.of(DynamoDbCheckpointStore.KEY_ATTRIBUTE, AttributeValue.fromS(key)))
                        .updateExpression("SET #c = :cp")
                        .expressionAttributeNames(Map.of("#c", "checkpoint"))
                        .expressionAttributeValues(Map.of(":cp", AttributeValue.fromN("4711"))));

        assertThatThrownBy(() -> store.tryAcquire(key, "node-b", LEASE))
                .isInstanceOf(AwsKinesisException.class)
                .hasMessageContaining("is of type N")
                .hasMessageNotContaining("4711");
        assertThatThrownBy(() -> store.read(key))
                .isInstanceOf(AwsKinesisException.class)
                .hasMessageContaining("is of type N");
        // the failed acquisition gave the lease back: another node can take it at once (and fails the same way)
        assertThatThrownBy(() -> store.tryAcquire(key, "node-c", LEASE)).isInstanceOf(AwsKinesisException.class);
    }

    @Test
    void theCheckpointOfTheFormerOwnerIsHandedToTheNewOne() {
        store.tryAcquire(key, "node-a", LEASE);
        assertThat(store.checkpoint(key, "node-a", "4711", LEASE)).isTrue();

        now.addAndGet(LEASE.toMillis() + 1);

        assertThat(store.tryAcquire(key, "node-b", LEASE).checkpoint()).isEqualTo("4711");
    }

    @Test
    void aReleasedLeaseCanBeTakenAtOnceAndKeepsItsCheckpoint() {
        store.tryAcquire(key, "node-a", LEASE);
        store.checkpoint(key, "node-a", "55", LEASE);
        store.release(key, "node-a");

        CheckpointStore.Acquisition taken = store.tryAcquire(key, "node-b", LEASE);

        assertThat(taken.acquired()).isTrue();
        assertThat(taken.checkpoint()).isEqualTo("55");
    }

    @Test
    void theEndMarkerIsKeptAcrossReleaseAndRestartAndReadableWithoutALease() {
        store.tryAcquire(key, "node-a", LEASE);
        assertThat(store.checkpoint(key, "node-a", CheckpointStore.SHARD_END, LEASE))
                .isTrue();
        store.release(key, "node-a");

        // a node that starts later (another store object on the same table) sees it
        DynamoDbCheckpointStore restarted =
                new DynamoDbCheckpointStore(LocalStackSupport.dynamo(), table, false, now::get);
        assertThat(restarted.read(key)).isEqualTo(CheckpointStore.SHARD_END);
        assertThat(restarted.tryAcquire(key, "node-c", LEASE).checkpoint()).isEqualTo(CheckpointStore.SHARD_END);
    }

    @Test
    void aReleaseByANodeThatLostTheLeaseDoesNotFreeTheLeaseOfTheNewOwner() {
        store.tryAcquire(key, "node-a", LEASE);
        now.addAndGet(LEASE.toMillis() + 1);
        store.tryAcquire(key, "node-b", LEASE);

        store.release(key, "node-a");

        assertThat(store.tryAcquire(key, "node-c", LEASE).acquired()).isFalse();
    }

    @Test
    void aStartMarkerIsStoredAndHandedToTheNodeThatTakesTheShardOver() {
        java.time.Instant start = java.time.Instant.ofEpochMilli(1_700_000_000_456L);
        store.tryAcquire(key, "node-a", LEASE);
        assertThat(store.checkpoint(key, "node-a", CheckpointStore.startMarker(start), LEASE))
                .isTrue();
        store.release(key, "node-a");

        DynamoDbCheckpointStore other = new DynamoDbCheckpointStore(LocalStackSupport.dynamo(), table, false, now::get);
        CheckpointStore.Acquisition taken = other.tryAcquire(key, "node-b", LEASE);

        assertThat(taken.acquired()).isTrue();
        assertThat(CheckpointStore.startOf(taken.checkpoint())).isEqualTo(start);
        assertThat(CheckpointStore.startOf(other.read(key))).isEqualTo(start);
    }
}
