/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named AWS connection: the region, an optional endpoint override (LocalStack, a VPC endpoint),
 * the credentials, the timeouts, the size limits of outbound records and the checkpoint store of the consumers. A plain
 * mutable bean so it binds from Spring Boot properties, XML or code; {@link AwsConnectionRegistry} validates it at
 * startup and never mutates it afterwards. The credentials never appear in {@link #toString()} or in a message.
 *
 * <p>Credentials: when neither {@code accessKey} nor {@code profile} is set, the AWS default provider chain is used
 * (environment, system properties, shared profile, container and instance credentials, web identity). Credentials are
 * never accepted per call.
 */
public class AwsConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(AwsConnectionConfig.class);

    /** The longest timeout accepted: an operational ceiling. */
    public static final Duration MAX_TIMEOUT = Duration.ofMinutes(10);

    /** The largest {@code maxRecordBytes} and {@code maxBatchBytes}: 10 MiB, the largest record and request of Kinesis. */
    public static final long MAX_RECORD_BYTES_LIMIT = 10L * 1024 * 1024;

    /** The default {@code maxRecordBytes}: 1 MiB, the default maximum record size of a stream. */
    public static final long DEFAULT_MAX_RECORD_BYTES = 1024L * 1024;

    /** The most records of one PutRecords request. */
    public static final int MAX_BATCH_RECORDS_LIMIT = 500;

    /** The default {@code maxBatchBytes}. */
    public static final long DEFAULT_MAX_BATCH_BYTES = 5L * 1024 * 1024;

    /**
     * The default {@code maxCallDuration}: 4 minutes. With the default timeouts the slowest {@code kinesis-put-records}
     * call that still succeeds takes 3 attempts (put-records-max-attempts) of up to 60 s (api-call-timeout) plus 0.3 s
     * of waits between them, 180.3 s; 4 minutes leaves that room and stays below the 5 minutes for which the job
     * executor locks a job by default, so a job that sends is not run a second time by another node while it waits.
     */
    public static final Duration DEFAULT_MAX_CALL_DURATION = Duration.ofMinutes(4);

    /** The most attempts for the records of one PutRecords call that the service rejected. */
    public static final int MAX_PUT_ATTEMPTS_LIMIT = 10;

    private static final Pattern TABLE_NAME = Pattern.compile("[a-zA-Z0-9_.-]{3,255}");

    private String endpoint;
    private String dynamoDbEndpoint;
    private String region;
    private String accessKey;
    private String secretKey;
    private String sessionToken;
    private String profile;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration socketTimeout = Duration.ofSeconds(30);
    private Duration apiCallAttemptTimeout = Duration.ofSeconds(30);
    private Duration apiCallTimeout = Duration.ofSeconds(60);
    private Duration maxCallDuration = DEFAULT_MAX_CALL_DURATION;
    private int maxConnections = 50;
    private boolean allowInsecureHttp;
    private long maxRecordBytes = DEFAULT_MAX_RECORD_BYTES;
    private int maxBatchRecords = MAX_BATCH_RECORDS_LIMIT;
    private long maxBatchBytes = DEFAULT_MAX_BATCH_BYTES;
    private int putRecordsMaxAttempts = 3;
    private CheckpointStoreType checkpointStore = CheckpointStoreType.DYNAMODB;
    private String checkpointTable = "operaton-kinesis-checkpoints";
    private boolean createCheckpointTable;
    private String workerId;

    /** Where the consumers keep their checkpoints and shard leases. */
    public enum CheckpointStoreType {
        /** A DynamoDB table: shared by all engine nodes, durable. The default. */
        DYNAMODB,
        /** Memory of this JVM: lost on restart, not shared between nodes; for tests and single-node trials. */
        MEMORY
    }

    /** Endpoint override for Kinesis (and DynamoDB, unless {@code dynamoDbEndpoint} is set); unset for AWS. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** Endpoint override for the DynamoDB checkpoint table; default: the {@code endpoint}. */
    public String getDynamoDbEndpoint() {
        return dynamoDbEndpoint;
    }

    public void setDynamoDbEndpoint(String dynamoDbEndpoint) {
        this.dynamoDbEndpoint = blankToNull(dynamoDbEndpoint);
    }

    /** AWS region; defaults to {@code us-east-1} with an endpoint override, else the AWS default region chain. */
    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = blankToNull(region);
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = blankToNull(accessKey);
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = blankToNull(secretKey);
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = blankToNull(sessionToken);
    }

    /** Named profile of the shared AWS credentials/config files. */
    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = blankToNull(profile);
    }

    /** Time to establish a connection, positive, at most {@link #MAX_TIMEOUT}. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Read timeout of one HTTP exchange, positive, at most {@link #MAX_TIMEOUT}. */
    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /** Deadline of one attempt of an API call (the SDK retries transient errors), at most {@link #MAX_TIMEOUT}. */
    public Duration getApiCallAttemptTimeout() {
        return apiCallAttemptTimeout;
    }

    public void setApiCallAttemptTimeout(Duration apiCallAttemptTimeout) {
        this.apiCallAttemptTimeout = apiCallAttemptTimeout;
    }

    /** Deadline of a whole API call including the SDK's retries; at least the attempt timeout, at most {@link #MAX_TIMEOUT}. */
    public Duration getApiCallTimeout() {
        return apiCallTimeout;
    }

    public void setApiCallTimeout(Duration apiCallTimeout) {
        this.apiCallTimeout = apiCallTimeout;
    }

    /**
     * Deadline of a whole {@code kinesis-put-records} call including the attempts that send rejected records again
     * and the waits between them; at least {@code apiCallTimeout}, at most {@link #MAX_TIMEOUT}, default
     * {@link #DEFAULT_MAX_CALL_DURATION}. Each attempt's api-call-timeout is cut to the time left. {@code
     * kinesis-put-record} is bounded by {@code apiCallTimeout} only.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    /** Size of the HTTP connection pool shared by Kinesis and DynamoDB, 1 to 1000. */
    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    /**
     * Allows {@code http://} endpoints that are not loopback addresses (SEC-3). Off by default: with it off, the
     * credentials and signed requests never travel in clear text to another host, and only {@code http} and
     * {@code https} endpoints are accepted. Setting it logs a warning at startup.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** The largest data blob plus partition key of one record, in bytes, 1 to {@link #MAX_RECORD_BYTES_LIMIT}. */
    public long getMaxRecordBytes() {
        return maxRecordBytes;
    }

    public void setMaxRecordBytes(long maxRecordBytes) {
        this.maxRecordBytes = maxRecordBytes;
    }

    /** The most records of one {@code kinesis-put-records} call, 1 to {@link #MAX_BATCH_RECORDS_LIMIT}. */
    public int getMaxBatchRecords() {
        return maxBatchRecords;
    }

    public void setMaxBatchRecords(int maxBatchRecords) {
        this.maxBatchRecords = maxBatchRecords;
    }

    /**
     * The largest total of data blobs and partition keys of one {@code kinesis-put-records} call, in bytes, at least
     * {@code maxRecordBytes} and at most {@link #MAX_RECORD_BYTES_LIMIT}.
     */
    public long getMaxBatchBytes() {
        return maxBatchBytes;
    }

    public void setMaxBatchBytes(long maxBatchBytes) {
        this.maxBatchBytes = maxBatchBytes;
    }

    /** How often the records a PutRecords call rejected are sent again before the call fails, 1 to 10. */
    public int getPutRecordsMaxAttempts() {
        return putRecordsMaxAttempts;
    }

    public void setPutRecordsMaxAttempts(int putRecordsMaxAttempts) {
        this.putRecordsMaxAttempts = putRecordsMaxAttempts;
    }

    public CheckpointStoreType getCheckpointStore() {
        return checkpointStore;
    }

    public void setCheckpointStore(CheckpointStoreType checkpointStore) {
        this.checkpointStore = checkpointStore;
    }

    /** The DynamoDB table with the checkpoints and leases (partition key {@code leaseKey}, string). */
    public String getCheckpointTable() {
        return checkpointTable;
    }

    public void setCheckpointTable(String checkpointTable) {
        this.checkpointTable = blankToNull(checkpointTable);
    }

    /** Whether a consumer creates a missing checkpoint table (on-demand capacity); off by default. */
    public boolean isCreateCheckpointTable() {
        return createCheckpointTable;
    }

    public void setCreateCheckpointTable(boolean createCheckpointTable) {
        this.createCheckpointTable = createCheckpointTable;
    }

    /**
     * The identity of this engine node as the owner of shard leases; default: a random id per start. Two nodes must
     * not share it.
     */
    public String getWorkerId() {
        return workerId;
    }

    public void setWorkerId(String workerId) {
        this.workerId = blankToNull(workerId);
    }

    /** Checks the configuration; throws {@link AwsKinesisException} naming the connection and the problem. */
    void validate(String connectionName) {
        String where = "AWS connection '" + connectionName + "': ";
        validateEndpoint(where, "endpoint", endpoint);
        validateEndpoint(where, "dynamo-db-endpoint", dynamoDbEndpoint);
        if ((accessKey == null) != (secretKey == null)) {
            throw new AwsKinesisException(where + "access-key and secret-key must be set together");
        }
        if (sessionToken != null && accessKey == null) {
            throw new AwsKinesisException(where + "session-token requires access-key and secret-key");
        }
        if (accessKey != null && profile != null) {
            throw new AwsKinesisException(where + "access-key and profile are mutually exclusive");
        }
        checkDuration(where, "connect-timeout", connectTimeout);
        checkDuration(where, "socket-timeout", socketTimeout);
        checkDuration(where, "api-call-attempt-timeout", apiCallAttemptTimeout);
        checkDuration(where, "api-call-timeout", apiCallTimeout);
        if (apiCallTimeout.compareTo(apiCallAttemptTimeout) < 0) {
            throw new AwsKinesisException(where + "api-call-timeout (" + apiCallTimeout
                    + ") must be at least api-call-attempt-timeout (" + apiCallAttemptTimeout + ")");
        }
        checkDuration(where, "max-call-duration", maxCallDuration);
        if (maxCallDuration.compareTo(apiCallTimeout) < 0) {
            throw new AwsKinesisException(where + "max-call-duration (" + maxCallDuration
                    + ") must be at least api-call-timeout (" + apiCallTimeout + ")");
        }
        if (maxConnections < 1 || maxConnections > 1000) {
            throw new AwsKinesisException(where + "max-connections must be between 1 and 1000, was " + maxConnections);
        }
        if (maxRecordBytes < 1 || maxRecordBytes > MAX_RECORD_BYTES_LIMIT) {
            throw new AwsKinesisException(where + "max-record-bytes must be between 1 and " + MAX_RECORD_BYTES_LIMIT
                    + " (10 MiB, the largest record of Kinesis), was " + maxRecordBytes);
        }
        if (maxBatchRecords < 1 || maxBatchRecords > MAX_BATCH_RECORDS_LIMIT) {
            throw new AwsKinesisException(where + "max-batch-records must be between 1 and " + MAX_BATCH_RECORDS_LIMIT
                    + " (the most records of a PutRecords call), was " + maxBatchRecords);
        }
        if (maxBatchBytes < maxRecordBytes || maxBatchBytes > MAX_RECORD_BYTES_LIMIT) {
            throw new AwsKinesisException(where + "max-batch-bytes must be between max-record-bytes (" + maxRecordBytes
                    + ") and " + MAX_RECORD_BYTES_LIMIT + " (10 MiB, the largest PutRecords request), was "
                    + maxBatchBytes);
        }
        if (putRecordsMaxAttempts < 1 || putRecordsMaxAttempts > MAX_PUT_ATTEMPTS_LIMIT) {
            throw new AwsKinesisException(where + "put-records-max-attempts must be between 1 and "
                    + MAX_PUT_ATTEMPTS_LIMIT + ", was " + putRecordsMaxAttempts);
        }
        if (checkpointStore == null) {
            throw new AwsKinesisException(where + "checkpoint-store must be DYNAMODB or MEMORY");
        }
        if (checkpointStore == CheckpointStoreType.DYNAMODB
                && (checkpointTable == null
                        || !TABLE_NAME.matcher(checkpointTable).matches())) {
            throw new AwsKinesisException(where
                    + "checkpoint-table must be a DynamoDB table name: 3 to 255 characters of letters, digits, '_',"
                    + " '-' and '.'");
        }
    }

    private static void checkDuration(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative() || value.compareTo(MAX_TIMEOUT) > 0) {
            throw new AwsKinesisException(
                    where + property + " must be a positive duration of at most " + MAX_TIMEOUT + ", was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "AwsConnectionConfig[endpoint=" + endpointForDisplay(endpoint) + ", region=" + region + ", profile="
                + profile + ", credentials=" + (accessKey != null ? "static" : "provider-chain") + "]";
    }

    /** The endpoint without user info (a URL can carry credentials). */
    private static String endpointForDisplay(String value) {
        if (value == null) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() >= 0 ? ":" + uri.getPort() : "");
        } catch (RuntimeException e) {
            return "(invalid)";
        }
    }

    /**
     * Checks an endpoint: a URL with scheme and host and no user info (a credential would be logged with it); only
     * {@code http} and {@code https}; plain {@code http} only to a loopback host unless {@code allow-insecure-http} is
     * set, which logs a warning. The messages never quote the value.
     */
    private void validateEndpoint(String where, String property, String value) {
        if (value == null) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new AwsKinesisException(where + property + " is not a valid URL (the value is not shown)");
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new AwsKinesisException(where + property + " is not a valid URL: scheme and host are required");
        }
        if (uri.getUserInfo() != null) {
            throw new AwsKinesisException(
                    where + property + " must not contain user info: credentials belong in access-key and secret-key");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new AwsKinesisException(
                    where + property + " must use http or https, was scheme '" + uri.getScheme() + "'");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new AwsKinesisException(where + property + " (host " + uri.getHost() + ")"
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and signed requests would travel in clear text)");
        }
        LOG.warn(
                "{}{} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and signed requests travel in clear text",
                where,
                property,
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    /**
     * A copy of every setting. The registry validates and keeps a copy, so a later change of the bound bean (a
     * property refresh, a setter call) can never bypass {@link #validate(String)}.
     */
    AwsConnectionConfig copy() {
        AwsConnectionConfig copy = new AwsConnectionConfig();
        copy.endpoint = endpoint;
        copy.dynamoDbEndpoint = dynamoDbEndpoint;
        copy.region = region;
        copy.accessKey = accessKey;
        copy.secretKey = secretKey;
        copy.sessionToken = sessionToken;
        copy.profile = profile;
        copy.connectTimeout = connectTimeout;
        copy.socketTimeout = socketTimeout;
        copy.apiCallAttemptTimeout = apiCallAttemptTimeout;
        copy.apiCallTimeout = apiCallTimeout;
        copy.maxCallDuration = maxCallDuration;
        copy.maxConnections = maxConnections;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.maxRecordBytes = maxRecordBytes;
        copy.maxBatchRecords = maxBatchRecords;
        copy.maxBatchBytes = maxBatchBytes;
        copy.putRecordsMaxAttempts = putRecordsMaxAttempts;
        copy.checkpointStore = checkpointStore;
        copy.checkpointTable = checkpointTable;
        copy.createCheckpointTable = createCheckpointTable;
        copy.workerId = workerId;
        return copy;
    }
}
