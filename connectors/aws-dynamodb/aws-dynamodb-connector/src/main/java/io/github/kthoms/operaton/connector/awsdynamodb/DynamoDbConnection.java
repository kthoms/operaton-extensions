/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import io.github.kthoms.operaton.connector.awsdynamodb.internal.ItemCodec;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemResponse;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/**
 * One configured DynamoDB connection: the operations of the connector on top of the AWS SDK v2 {@link
 * DynamoDbClient}. Instances are created by {@link DynamoDbConnectionRegistry}. Items and keys are plain Java
 * maps (see the README for the value types).
 *
 * <p>Thread-safe: the SDK client is thread-safe and this class holds no other mutable state. Every failure is
 * thrown as {@link DynamoDbConnectorException} (or a subclass) naming the operation and table; a failed condition
 * is a {@link DynamoDbConditionFailedException}.
 */
public final class DynamoDbConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(DynamoDbConnection.class);
    private static final String DEFAULT_REGION = "us-east-1";

    private final String name;
    private final DynamoDbConnectionConfig config;
    private final AwsCredentialsProvider credentials;
    private final DynamoDbClient client;

    DynamoDbConnection(String name, DynamoDbConnectionConfig config) {
        this.name = name;
        this.config = config;
        this.credentials = credentialsOf(config);
        String regionName =
                config.getRegion() != null ? config.getRegion() : config.getEndpoint() != null ? DEFAULT_REGION : null;
        var builder = DynamoDbClient.builder()
                .credentialsProvider(credentials)
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(config.getCallTimeout())
                        .apiCallAttemptTimeout(config.getSocketTimeout())
                        .build())
                .httpClientBuilder(ApacheHttpClient.builder()
                        .connectionTimeout(config.getConnectTimeout())
                        .socketTimeout(config.getSocketTimeout()));
        if (regionName != null) {
            builder.region(Region.of(regionName));
        }
        if (config.getEndpoint() != null) {
            builder.endpointOverride(URI.create(config.getEndpoint()));
        }
        this.client = builder.build();
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /** A copy of the validated configuration: changing it does not change this connection. */
    public DynamoDbConnectionConfig config() {
        return config.copy();
    }

    /** Result of a query: {@code nextKey} is {@code null} when DynamoDB has nothing more to read. */
    public record QueryResult(List<Map<String, Object>> items, Map<String, Object> nextKey) {}

    /** Reads one item; empty when no item has the key. */
    public Optional<Map<String, Object>> get(
            String table,
            Map<String, Object> key,
            boolean consistentRead,
            String projectionExpression,
            Map<String, String> expressionAttributeNames) {
        GetItemRequest.Builder request = GetItemRequest.builder()
                .tableName(table)
                .key(ItemCodec.toItem(key, "key"))
                .consistentRead(consistentRead);
        if (projectionExpression != null) {
            request.projectionExpression(projectionExpression);
        }
        if (expressionAttributeNames != null && !expressionAttributeNames.isEmpty()) {
            request.expressionAttributeNames(expressionAttributeNames);
        }
        try {
            GetItemResponse response = client.getItem(request.build());
            LOG.debug("Read item {} of table {}: {}", key.keySet(), table, response.hasItem());
            return response.hasItem() ? Optional.of(ItemCodec.fromItem(response.item())) : Optional.empty();
        } catch (SdkException e) {
            throw failure("get an item of", table, e);
        }
    }

    /**
     * Writes an item, replacing one with the same key. Returns the replaced item when {@code returnOldItem} is
     * set and there was one.
     */
    public Optional<Map<String, Object>> put(
            String table,
            Map<String, Object> item,
            String conditionExpression,
            Map<String, String> expressionAttributeNames,
            Map<String, Object> expressionAttributeValues,
            boolean returnOldItem) {
        PutItemRequest.Builder request =
                PutItemRequest.builder().tableName(table).item(ItemCodec.toItem(item, "item"));
        if (returnOldItem) {
            request.returnValues(ReturnValue.ALL_OLD);
        }
        condition(
                request::conditionExpression,
                request::expressionAttributeNames,
                request::expressionAttributeValues,
                conditionExpression,
                expressionAttributeNames,
                expressionAttributeValues);
        try {
            PutItemResponse response = client.putItem(request.build());
            LOG.debug("Wrote an item to table {}", table);
            return response.hasAttributes() ? Optional.of(ItemCodec.fromItem(response.attributes())) : Optional.empty();
        } catch (ConditionalCheckFailedException e) {
            throw conditionFailed("put an item into", table, e);
        } catch (SdkException e) {
            throw failure("put an item into", table, e);
        }
    }

    /**
     * Updates an item (creating it when no item has the key), applying the update expression. Returns the
     * attributes selected by {@code returnValues}; empty for {@code NONE}.
     */
    public Optional<Map<String, Object>> update(
            String table,
            Map<String, Object> key,
            String updateExpression,
            String conditionExpression,
            Map<String, String> expressionAttributeNames,
            Map<String, Object> expressionAttributeValues,
            ReturnValue returnValues) {
        UpdateItemRequest.Builder request = UpdateItemRequest.builder()
                .tableName(table)
                .key(ItemCodec.toItem(key, "key"))
                .updateExpression(updateExpression)
                .returnValues(returnValues);
        condition(
                request::conditionExpression,
                request::expressionAttributeNames,
                request::expressionAttributeValues,
                conditionExpression,
                expressionAttributeNames,
                expressionAttributeValues);
        try {
            UpdateItemResponse response = client.updateItem(request.build());
            LOG.debug("Updated an item of table {}", table);
            return response.hasAttributes() ? Optional.of(ItemCodec.fromItem(response.attributes())) : Optional.empty();
        } catch (ConditionalCheckFailedException e) {
            throw conditionFailed("update an item of", table, e);
        } catch (SdkException e) {
            throw failure("update an item of", table, e);
        }
    }

    /**
     * Deletes an item (deleting is idempotent: no item with the key is not an error). Returns the deleted item
     * when {@code returnOldItem} is set and there was one.
     */
    public Optional<Map<String, Object>> delete(
            String table,
            Map<String, Object> key,
            String conditionExpression,
            Map<String, String> expressionAttributeNames,
            Map<String, Object> expressionAttributeValues,
            boolean returnOldItem) {
        DeleteItemRequest.Builder request =
                DeleteItemRequest.builder().tableName(table).key(ItemCodec.toItem(key, "key"));
        if (returnOldItem) {
            request.returnValues(ReturnValue.ALL_OLD);
        }
        condition(
                request::conditionExpression,
                request::expressionAttributeNames,
                request::expressionAttributeValues,
                conditionExpression,
                expressionAttributeNames,
                expressionAttributeValues);
        try {
            DeleteItemResponse response = client.deleteItem(request.build());
            LOG.debug("Deleted an item of table {}", table);
            return response.hasAttributes() ? Optional.of(ItemCodec.fromItem(response.attributes())) : Optional.empty();
        } catch (ConditionalCheckFailedException e) {
            throw conditionFailed("delete an item of", table, e);
        } catch (SdkException e) {
            throw failure("delete an item of", table, e);
        }
    }

    /**
     * Queries by partition key and optional sort-key condition, following DynamoDB's pages until {@code maxItems}
     * items were read, the result is exhausted, or a bound is hit: reading more than {@code maxResponseBytes} of
     * item data, or taking longer than the call timeout, fails the call.
     *
     * @return the items and, when DynamoDB reported more to read, the key to continue from
     */
    public QueryResult query(
            String table,
            String indexName,
            String keyConditionExpression,
            String filterExpression,
            String projectionExpression,
            Map<String, String> expressionAttributeNames,
            Map<String, Object> expressionAttributeValues,
            boolean scanIndexForward,
            boolean consistentRead,
            Map<String, Object> exclusiveStartKey,
            int maxItems) {
        if (maxItems < 1 || maxItems > DynamoDbConnectionConfig.MAX_ITEMS_CEILING) {
            throw new DynamoDbConnectorException("Cannot query table " + table + ": maxItems must be between 1 and "
                    + DynamoDbConnectionConfig.MAX_ITEMS_CEILING + ", was " + maxItems);
        }
        Map<String, AttributeValue> startKey =
                exclusiveStartKey == null ? null : ItemCodec.toItem(exclusiveStartKey, "exclusiveStartKey");
        QueryRequest.Builder template = QueryRequest.builder()
                .tableName(table)
                .keyConditionExpression(keyConditionExpression)
                .scanIndexForward(scanIndexForward)
                .consistentRead(consistentRead);
        if (indexName != null) {
            template.indexName(indexName);
        }
        if (filterExpression != null) {
            template.filterExpression(filterExpression);
        }
        if (projectionExpression != null) {
            template.projectionExpression(projectionExpression);
        }
        if (expressionAttributeNames != null && !expressionAttributeNames.isEmpty()) {
            template.expressionAttributeNames(expressionAttributeNames);
        }
        if (expressionAttributeValues != null && !expressionAttributeValues.isEmpty()) {
            Map<String, AttributeValue> values =
                    ItemCodec.toItem(expressionAttributeValues, "expressionAttributeValues");
            template.expressionAttributeValues(values);
        }
        long deadline = System.nanoTime() + config.getCallTimeout().toNanos();
        long maxBytes = config.getMaxResponseBytes();
        List<Map<String, Object>> items = new ArrayList<>();
        long bytes = 0;
        Map<String, AttributeValue> next = startKey;
        Map<String, AttributeValue> last;
        try {
            do {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new DynamoDbConnectorException("Cannot query table " + table + ": the call timeout of "
                            + config.getCallTimeout() + " passed after " + items.size()
                            + " items; raise 'call-timeout' or narrow the key condition");
                }
                QueryRequest.Builder page = template.copy()
                        .limit(maxItems - items.size())
                        .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofNanos(remaining))
                                .apiCallAttemptTimeout(Duration.ofNanos(Math.min(
                                        remaining, config.getSocketTimeout().toNanos()))));
                if (next != null) {
                    page.exclusiveStartKey(next);
                }
                QueryResponse response = client.query(page.build());
                for (Map<String, AttributeValue> item : response.items()) {
                    bytes += ItemCodec.estimatedSize(item);
                    if (bytes > maxBytes) {
                        throw new DynamoDbConnectorException("Cannot query table " + table + ": the items read exceed "
                                + maxBytes + " bytes after " + items.size()
                                + " items; raise 'max-response-bytes', lower 'maxItems' or narrow the query");
                    }
                    items.add(ItemCodec.fromItem(item));
                }
                last = response.hasLastEvaluatedKey() ? response.lastEvaluatedKey() : null;
                next = last;
            } while (last != null && items.size() < maxItems);
        } catch (DynamoDbConnectorException e) {
            throw e;
        } catch (SdkException e) {
            throw failure("query", table, e);
        }
        LOG.debug("Queried table {}: {} items, more={}", table, items.size(), last != null);
        return new QueryResult(items, last == null ? null : ItemCodec.fromItem(last));
    }

    @Override
    public void close() {
        try {
            client.close();
        } finally {
            if (credentials instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception e) {
                    LOG.warn("Closing the credentials provider of DynamoDB connection '{}' failed", name, e);
                }
            }
        }
    }

    private static void condition(
            Consumer<String> conditionSetter,
            Consumer<Map<String, String>> namesSetter,
            Consumer<Map<String, AttributeValue>> valuesSetter,
            String conditionExpression,
            Map<String, String> names,
            Map<String, Object> values) {
        if (conditionExpression != null) {
            conditionSetter.accept(conditionExpression);
        }
        if (names != null && !names.isEmpty()) {
            namesSetter.accept(names);
        }
        if (values != null && !values.isEmpty()) {
            valuesSetter.accept(ItemCodec.toItem(values, "expressionAttributeValues"));
        }
    }

    private static DynamoDbConditionFailedException conditionFailed(
            String operation, String table, ConditionalCheckFailedException cause) {
        return new DynamoDbConditionFailedException(
                "Cannot " + operation + " table " + table
                        + ": ConditionalCheckFailed: the condition expression was not met",
                cause);
    }

    private static DynamoDbConnectorException failure(String operation, String table, SdkException cause) {
        String detail = cause instanceof DynamoDbException dynamo && dynamo.awsErrorDetails() != null
                ? dynamo.awsErrorDetails().errorCode() + " (HTTP " + dynamo.statusCode() + ")"
                : cause.getClass().getSimpleName();
        return new DynamoDbConnectorException(
                "Cannot " + operation + " table " + table + ": " + detail + ": " + cause.getMessage(), cause);
    }

    private static AwsCredentialsProvider credentialsOf(DynamoDbConnectionConfig config) {
        if (config.getAccessKey() != null) {
            return StaticCredentialsProvider.create(
                    config.getSessionToken() != null
                            ? AwsSessionCredentials.create(
                                    config.getAccessKey(), config.getSecretKey(), config.getSessionToken())
                            : AwsBasicCredentials.create(config.getAccessKey(), config.getSecretKey()));
        }
        if (config.getProfile() != null) {
            return ProfileCredentialsProvider.create(config.getProfile());
        }
        return DefaultCredentialsProvider.builder().build();
    }
}
