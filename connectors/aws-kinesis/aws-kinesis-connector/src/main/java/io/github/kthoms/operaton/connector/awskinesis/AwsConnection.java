/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import io.github.kthoms.operaton.connector.awskinesis.inbound.CheckpointStore;
import io.github.kthoms.operaton.connector.awskinesis.inbound.DynamoDbCheckpointStore;
import io.github.kthoms.operaton.connector.awskinesis.inbound.MemoryCheckpointStore;
import io.github.kthoms.operaton.connector.awskinesis.internal.Failures;
import java.net.URI;
import java.util.UUID;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.core.client.builder.SdkSyncClientBuilder;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.utils.SdkAutoCloseable;

/**
 * One configured AWS connection: a Kinesis and a DynamoDB client on a shared HTTP client, created on first use.
 * Instances are created by {@link AwsConnectionRegistry}. Every call has the deadlines of the configuration (connect,
 * socket, one attempt and the whole call including the SDK's retries).
 *
 * <p>Thread-safe: the SDK clients are thread-safe and they are created under a lock.
 */
public final class AwsConnection implements AutoCloseable {

    private static final String DEFAULT_REGION = "us-east-1";

    private final String name;
    private final AwsConnectionConfig config;
    private final AwsCredentialsProvider credentials;
    private final SdkHttpClient httpClient;
    private final String workerId;
    private KinesisClient kinesis;
    private DynamoDbClient dynamoDb;
    private CheckpointStore checkpointStore;
    private boolean closed;

    AwsConnection(String name, AwsConnectionConfig config) {
        this.name = name;
        this.config = config;
        this.credentials = credentialsOf(config);
        this.workerId = config.getWorkerId() != null
                ? config.getWorkerId()
                : UUID.randomUUID().toString();
        this.httpClient = ApacheHttpClient.builder()
                .connectionTimeout(config.getConnectTimeout())
                .socketTimeout(config.getSocketTimeout())
                .maxConnections(config.getMaxConnections())
                .build();
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /**
     * A copy of the validated configuration: changing it does not change this connection, so a caller can never
     * bypass validation through it.
     */
    public AwsConnectionConfig config() {
        return config.copy();
    }

    /** The identity of this node as the owner of shard leases: the configured worker id or a random one. */
    public String workerId() {
        return workerId;
    }

    /**
     * The Kinesis client.
     *
     * @throws AwsKinesisException when the client cannot be created (for example no region can be determined)
     */
    public synchronized KinesisClient kinesis() {
        requireOpen();
        if (kinesis == null) {
            try {
                kinesis =
                        configure(KinesisClient.builder(), config.getEndpoint()).build();
            } catch (SdkException e) {
                throw new AwsKinesisException(
                        "Cannot create the Kinesis client of AWS connection '" + name + "': " + Failures.reason(e),
                        Failures.withoutMessages(e));
            }
        }
        return kinesis;
    }

    /**
     * The DynamoDB client of the checkpoint table.
     *
     * @throws AwsKinesisException when the client cannot be created (for example no region can be determined)
     */
    public synchronized DynamoDbClient dynamoDb() {
        requireOpen();
        if (dynamoDb == null) {
            try {
                String endpoint =
                        config.getDynamoDbEndpoint() != null ? config.getDynamoDbEndpoint() : config.getEndpoint();
                dynamoDb = configure(DynamoDbClient.builder(), endpoint).build();
            } catch (SdkException e) {
                throw new AwsKinesisException(
                        "Cannot create the DynamoDB client of AWS connection '" + name + "': " + Failures.reason(e),
                        Failures.withoutMessages(e));
            }
        }
        return dynamoDb;
    }

    /**
     * The checkpoint store of the consumers of this connection, as configured by {@code checkpoint-store}: one DynamoDB
     * table, or the memory of this JVM. The same instance for every consumer of the connection.
     *
     * @throws AwsKinesisException when the DynamoDB client cannot be created
     */
    public synchronized CheckpointStore checkpointStore() {
        requireOpen();
        if (checkpointStore == null) {
            checkpointStore = config.getCheckpointStore() == AwsConnectionConfig.CheckpointStoreType.MEMORY
                    ? new MemoryCheckpointStore()
                    : new DynamoDbCheckpointStore(
                            dynamoDb(), config.getCheckpointTable(), config.isCreateCheckpointTable());
        }
        return checkpointStore;
    }

    private void requireOpen() {
        if (closed) {
            throw new AwsKinesisException("AWS connection '" + name + "' is closed");
        }
    }

    private <B extends AwsClientBuilder<B, ?> & SdkSyncClientBuilder<B, ?>> B configure(B builder, String endpoint) {
        builder.credentialsProvider(credentials)
                .httpClient(httpClient)
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallAttemptTimeout(config.getApiCallAttemptTimeout())
                        .apiCallTimeout(config.getApiCallTimeout())
                        .build());
        Region region = region();
        if (region != null) {
            builder.region(region);
        }
        if (endpoint != null) {
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder;
    }

    private Region region() {
        if (config.getRegion() != null) {
            return Region.of(config.getRegion());
        }
        return config.getEndpoint() != null ? Region.of(DEFAULT_REGION) : null;
    }

    @Override
    public synchronized void close() {
        closed = true;
        checkpointStore = null;
        RuntimeException first = null;
        // every resource is closed even when an earlier close fails; the first failure is rethrown, the rest are
        // attached to it
        for (AutoCloseable resource : new AutoCloseable[] {kinesis, dynamoDb, httpClient, closeableCredentials()}) {
            if (resource == null) {
                continue;
            }
            try {
                resource.close();
            } catch (Exception e) {
                RuntimeException failure = e instanceof RuntimeException re
                        ? re
                        : new AwsKinesisException("closing AWS connection '" + name + "' failed", e);
                if (first == null) {
                    first = failure;
                } else {
                    first.addSuppressed(failure);
                }
            }
        }
        kinesis = null;
        dynamoDb = null;
        if (first != null) {
            throw first;
        }
    }

    private AutoCloseable closeableCredentials() {
        return credentials instanceof SdkAutoCloseable closeable ? closeable::close : null;
    }

    private static AwsCredentialsProvider credentialsOf(AwsConnectionConfig config) {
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
