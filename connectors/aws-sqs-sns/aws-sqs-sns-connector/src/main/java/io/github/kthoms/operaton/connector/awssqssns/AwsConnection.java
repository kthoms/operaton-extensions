/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import java.net.URI;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;
import software.amazon.awssdk.utils.SdkAutoCloseable;

/**
 * One configured AWS connection: an SQS and an SNS client on a shared HTTP client, created on first use. Instances
 * are created by {@link AwsConnectionRegistry}.
 *
 * <p>Thread-safe: the SDK clients are thread-safe, they are created under a lock and queue URLs are cached in a
 * concurrent map.
 */
public final class AwsConnection implements AutoCloseable {

    private static final String DEFAULT_REGION = "us-east-1";

    private final String name;
    private final AwsConnectionConfig config;
    private final AwsCredentialsProvider credentials;
    private final SdkHttpClient httpClient;
    private final ConcurrentMap<String, String> queueUrls = new ConcurrentHashMap<>();
    private SqsClient sqs;
    private SnsClient sns;
    private boolean closed;

    AwsConnection(String name, AwsConnectionConfig config) {
        this.name = name;
        this.config = config;
        this.credentials = credentialsOf(config);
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

    /**
     * The SQS client.
     *
     * @throws AwsSqsSnsException when the client cannot be created (for example no region can be determined)
     */
    public synchronized SqsClient sqs() {
        if (closed) {
            throw new AwsSqsSnsException("AWS connection '" + name + "' is closed");
        }
        if (sqs == null) {
            try {
                var builder =
                        SqsClient.builder().credentialsProvider(credentials).httpClient(httpClient);
                Region region = region();
                if (region != null) {
                    builder.region(region);
                }
                if (config.getEndpoint() != null) {
                    builder.endpointOverride(URI.create(config.getEndpoint()));
                }
                sqs = builder.build();
            } catch (SdkException e) {
                throw new AwsSqsSnsException(
                        "Cannot create the SQS client of AWS connection '" + name + "': " + e.getMessage(), e);
            }
        }
        return sqs;
    }

    /**
     * The SNS client.
     *
     * @throws AwsSqsSnsException when the client cannot be created (for example no region can be determined)
     */
    public synchronized SnsClient sns() {
        if (closed) {
            throw new AwsSqsSnsException("AWS connection '" + name + "' is closed");
        }
        if (sns == null) {
            try {
                var builder =
                        SnsClient.builder().credentialsProvider(credentials).httpClient(httpClient);
                Region region = region();
                if (region != null) {
                    builder.region(region);
                }
                if (config.getEndpoint() != null) {
                    builder.endpointOverride(URI.create(config.getEndpoint()));
                }
                sns = builder.build();
            } catch (SdkException e) {
                throw new AwsSqsSnsException(
                        "Cannot create the SNS client of AWS connection '" + name + "': " + e.getMessage(), e);
            }
        }
        return sns;
    }

    /**
     * The URL of a queue: a queue URL ({@code http://} or {@code https://}) is returned as it is, a queue name is
     * looked up once and cached.
     *
     * @throws AwsSqsSnsException when the queue does not exist or the lookup fails
     */
    public String queueUrl(String queue) {
        if (queue == null || queue.isBlank()) {
            throw new AwsSqsSnsException("AWS connection '" + name + "': a queue name or URL is required");
        }
        if (queue.startsWith("http://") || queue.startsWith("https://")) {
            return queue;
        }
        String cached = queueUrls.get(queue);
        if (cached != null) {
            return cached;
        }
        try {
            String url = sqs().getQueueUrl(b -> b.queueName(queue)).queueUrl();
            queueUrls.put(queue, url);
            return url;
        } catch (QueueDoesNotExistException e) {
            throw new AwsSqsSnsException("Queue '" + queue + "' does not exist (AWS connection '" + name + "')", e);
        } catch (SdkException e) {
            throw new AwsSqsSnsException(
                    "Cannot resolve the URL of queue '" + queue + "' (AWS connection '" + name + "'): "
                            + e.getMessage(),
                    e);
        }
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
        if (sqs != null) {
            sqs.close();
            sqs = null;
        }
        if (sns != null) {
            sns.close();
            sns = null;
        }
        httpClient.close();
        if (credentials instanceof SdkAutoCloseable closeable) {
            closeable.close();
        }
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
