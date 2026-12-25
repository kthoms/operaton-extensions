/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;
import io.github.kthoms.operaton.connector.awskinesis.internal.Failures;
import java.time.Duration;
import java.util.Map;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeTableResponse;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/**
 * A {@link CheckpointStore} in a DynamoDB table with the partition key {@value #KEY_ATTRIBUTE} (string). Each shard is
 * one item with the attributes {@code leaseOwner}, {@code leaseExpiresAt} (epoch milliseconds of the owner's clock) and
 * {@code checkpoint} (a sequence number, the end marker or the start marker of a {@code LATEST} shard, see
 * {@link CheckpointStore}). Every write is a conditional update, so two nodes can never both own a lease; the expiry is
 * compared with the clock of the node that asks, so the clocks of the nodes must agree within a fraction of the lease
 * duration. Thread-safe (the DynamoDB client is).
 */
public final class DynamoDbCheckpointStore implements CheckpointStore {

    /** The name of the partition key of the table. */
    public static final String KEY_ATTRIBUTE = "leaseKey";

    private static final Logger LOG = LoggerFactory.getLogger(DynamoDbCheckpointStore.class);
    private static final Duration TABLE_WAIT = Duration.ofSeconds(60);

    private final DynamoDbClient dynamo;
    private final String table;
    private final boolean createTable;
    private final LongSupplier clock;

    /**
     * @param dynamo the client, with its deadlines
     * @param table the table name
     * @param createTable whether {@link #prepare()} creates a missing table (on-demand capacity)
     */
    public DynamoDbCheckpointStore(DynamoDbClient dynamo, String table, boolean createTable) {
        this(dynamo, table, createTable, System::currentTimeMillis);
    }

    /** As above, with a clock (epoch milliseconds) for tests. */
    public DynamoDbCheckpointStore(DynamoDbClient dynamo, String table, boolean createTable, LongSupplier clock) {
        this.dynamo = dynamo;
        this.table = table;
        this.createTable = createTable;
        this.clock = clock;
    }

    @Override
    public void prepare() {
        try {
            checkKey(dynamo.describeTable(b -> b.tableName(table)));
            return;
        } catch (ResourceNotFoundException e) {
            if (!createTable) {
                throw new AwsKinesisException("The DynamoDB checkpoint table '" + table
                        + "' does not exist: create it with the partition key " + KEY_ATTRIBUTE
                        + " (string), or set create-checkpoint-table=true");
            }
        } catch (SdkException e) {
            throw failure("Cannot describe the DynamoDB checkpoint table '" + table + "'", e);
        }
        try {
            dynamo.createTable(CreateTableRequest.builder()
                    .tableName(table)
                    .attributeDefinitions(AttributeDefinition.builder()
                            .attributeName(KEY_ATTRIBUTE)
                            .attributeType(ScalarAttributeType.S)
                            .build())
                    .keySchema(KeySchemaElement.builder()
                            .attributeName(KEY_ATTRIBUTE)
                            .keyType(KeyType.HASH)
                            .build())
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .build());
            LOG.info("Created the DynamoDB checkpoint table '{}'", table);
        } catch (ResourceInUseException e) {
            LOG.debug("The DynamoDB checkpoint table '{}' was created by another node", table);
        } catch (SdkException e) {
            throw failure("Cannot create the DynamoDB checkpoint table '" + table + "'", e);
        }
        try {
            dynamo.waiter().waitUntilTableExists(b -> b.tableName(table), w -> w.waitTimeout(TABLE_WAIT));
            checkKey(dynamo.describeTable(b -> b.tableName(table)));
        } catch (SdkException e) {
            throw failure("The DynamoDB checkpoint table '" + table + "' did not become active", e);
        }
    }

    private void checkKey(DescribeTableResponse description) {
        boolean ok = description.table().keySchema().stream()
                .anyMatch(k -> k.keyType() == KeyType.HASH && KEY_ATTRIBUTE.equals(k.attributeName()));
        if (!ok) {
            throw new AwsKinesisException("The DynamoDB checkpoint table '" + table + "' must have the partition key "
                    + KEY_ATTRIBUTE + " (string)");
        }
    }

    @Override
    public Acquisition tryAcquire(String key, String owner, Duration leaseDuration) {
        long now = clock.getAsLong();
        try {
            UpdateItemResponse response = dynamo.updateItem(UpdateItemRequest.builder()
                    .tableName(table)
                    .key(key(key))
                    .updateExpression("SET #o = :me, #e = :exp")
                    .conditionExpression("attribute_not_exists(#o) OR #o = :me OR #e < :now")
                    .expressionAttributeNames(Map.of("#o", "leaseOwner", "#e", "leaseExpiresAt"))
                    .expressionAttributeValues(Map.of(
                            ":me", text(owner),
                            ":exp", number(now + leaseDuration.toMillis()),
                            ":now", number(now)))
                    .returnValues(ReturnValue.ALL_NEW)
                    .build());
            String checkpoint;
            try {
                checkpoint = checkpointOf(response.attributes());
            } catch (UnknownCheckpointException e) {
                // the lease was taken: give it back before failing, the shard is not read
                try {
                    release(key, owner);
                } catch (AwsKinesisException releaseFailure) {
                    e.addSuppressed(releaseFailure);
                }
                throw e;
            }
            return new Acquisition(true, checkpoint);
        } catch (ConditionalCheckFailedException e) {
            return new Acquisition(false, null);
        } catch (SdkException e) {
            throw failure("Cannot take a shard lease in the DynamoDB checkpoint table '" + table + "'", e);
        }
    }

    @Override
    public boolean renew(String key, String owner, Duration leaseDuration) {
        return ownerUpdate(
                key,
                owner,
                "SET #e = :exp",
                Map.of("#o", "leaseOwner", "#e", "leaseExpiresAt"),
                Map.of(":me", text(owner), ":exp", number(clock.getAsLong() + leaseDuration.toMillis())),
                "renew a shard lease");
    }

    @Override
    public boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration) {
        return ownerUpdate(
                key,
                owner,
                "SET #c = :cp, #e = :exp",
                Map.of("#o", "leaseOwner", "#e", "leaseExpiresAt", "#c", "checkpoint"),
                Map.of(
                        ":me", text(owner),
                        ":cp", text(sequenceNumber),
                        ":exp", number(clock.getAsLong() + leaseDuration.toMillis())),
                "store a checkpoint");
    }

    @Override
    public void release(String key, String owner) {
        ownerUpdate(
                key,
                owner,
                "SET #e = :zero",
                Map.of("#o", "leaseOwner", "#e", "leaseExpiresAt"),
                Map.of(":me", text(owner), ":zero", number(0)),
                "release a shard lease");
    }

    @Override
    public String read(String key) {
        try {
            GetItemResponse response =
                    dynamo.getItem(b -> b.tableName(table).key(key(key)).consistentRead(true));
            if (!response.hasItem()) {
                return null;
            }
            return checkpointOf(response.item());
        } catch (SdkException e) {
            throw failure("Cannot read a checkpoint from the DynamoDB table '" + table + "'", e);
        }
    }

    /**
     * The {@code checkpoint} attribute of an item, {@code null} when it has none.
     *
     * @throws UnknownCheckpointException when the attribute exists but is not a string (written by hand or by another tool):
     *     reading it as "no checkpoint" would start the shard again from start-position
     */
    private String checkpointOf(Map<String, AttributeValue> item) {
        AttributeValue checkpoint = item == null ? null : item.get("checkpoint");
        if (checkpoint == null) {
            return null;
        }
        if (checkpoint.type() != AttributeValue.Type.S) {
            throw new UnknownCheckpointException("The checkpoint attribute in the DynamoDB checkpoint table '" + table
                    + "' is of type " + checkpoint.type() + ", not a string (S); delete or fix the entry of the shard");
        }
        return checkpoint.s();
    }

    private boolean ownerUpdate(
            String key,
            String owner,
            String update,
            Map<String, String> names,
            Map<String, AttributeValue> values,
            String what) {
        try {
            dynamo.updateItem(UpdateItemRequest.builder()
                    .tableName(table)
                    .key(key(key))
                    .updateExpression(update)
                    .conditionExpression("#o = :me")
                    .expressionAttributeNames(names)
                    .expressionAttributeValues(values)
                    .build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        } catch (SdkException e) {
            throw failure("Cannot " + what + " in the DynamoDB checkpoint table '" + table + "'", e);
        }
    }

    private static Map<String, AttributeValue> key(String key) {
        return Map.of(KEY_ATTRIBUTE, text(key));
    }

    private static AttributeValue text(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue number(long value) {
        return AttributeValue.builder().n(Long.toString(value)).build();
    }

    private static AwsKinesisException failure(String what, SdkException e) {
        return new AwsKinesisException(what + ": " + Failures.reason(e), Failures.withoutMessages(e));
    }
}
