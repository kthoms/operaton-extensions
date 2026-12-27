/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.spring;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.awskinesis.inbound.FailureHandling;
import io.github.kthoms.operaton.connector.awskinesis.inbound.InboundAction;
import io.github.kthoms.operaton.connector.awskinesis.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awskinesis.inbound.KinesisProcessConsumer;
import io.github.kthoms.operaton.connector.awskinesis.inbound.StartPosition;
import io.github.kthoms.operaton.connector.awskinesis.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.aws-kinesis.*}; they only map onto the plugin's configuration, which
 * validates them (CFG-2).
 */
@ConfigurationProperties(prefix = AwsKinesisConnectorProperties.PREFIX)
public class AwsKinesisConnectorProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.aws-kinesis";

    /** Whether the integration is configured at all. */
    private boolean enabled = true;

    /** The connection used when a call or subscription names none; optional when exactly one is configured. */
    private String defaultConnection;

    /** The named AWS connections (region, endpoint, credentials, timeouts, limits, checkpoint store). */
    private Map<String, AwsConnectionConfig> connections = new LinkedHashMap<>();

    /**
     * Longest text stored as a string variable, 1 to 4000; a longer text (a mapped inbound value, the shard id and
     * sequence number the delegate writes) is stored as a JSON object value, which needs Spin JSON. 2000 is the text
     * column on Oracle; on the other databases you may raise it to 4000.
     */
    private int stringVariableLimit = AwsConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Delivery delivery = new Delivery();

    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: records that start processes or correlate messages. */
    private List<Subscription> subscriptions = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultConnection() {
        return defaultConnection;
    }

    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, AwsConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, AwsConnectionConfig> connections) {
        this.connections = connections;
    }

    public Delivery getDelivery() {
        return delivery;
    }

    public Consumer getConsumer() {
        return consumer;
    }

    public List<Subscription> getSubscriptions() {
        return subscriptions;
    }

    public void setSubscriptions(List<Subscription> subscriptions) {
        this.subscriptions = subscriptions;
    }

    /** Outbound side: what happens to records that are put after the commit. */
    public static class Delivery {

        /** What to do when an after-commit put fails: LOG or THROW. */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;

        /** The sender threads of after-commit puts. */
        private final AfterCommit afterCommit = new AfterCommit();

        public DeliveryFailureMode getFailureMode() {
            return failureMode;
        }

        public void setFailureMode(DeliveryFailureMode failureMode) {
            this.failureMode = failureMode;
        }

        public AfterCommit getAfterCommit() {
            return afterCommit;
        }
    }

    /**
     * The bounded sender threads of after-commit puts: the engine thread that commits only hands a put over, so an
     * unreachable AWS never holds an engine thread or a database connection.
     */
    public static class AfterCommit {

        /** The number of sender threads, 1 to 256; with more than one the order of puts is not defined. */
        private int threads = AfterCommitDispatcher.DEFAULT_THREADS;

        /** How many puts may wait for a free thread, 1 to 1,000,000. */
        private int queueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;

        /** How long stopping waits for queued and running puts, at most 5 minutes. */
        private Duration shutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;

        public int getThreads() {
            return threads;
        }

        public void setThreads(int threads) {
            this.threads = threads;
        }

        public int getQueueCapacity() {
            return queueCapacity;
        }

        public void setQueueCapacity(int queueCapacity) {
            this.queueCapacity = queueCapacity;
        }

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** Inbound side, common to all subscriptions. */
    public static class Consumer {

        /** How long stopping waits for the record in progress. */
        private Duration shutdownTimeout = KinesisProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT;

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound route; see the README. */
    public static class Subscription {

        /** Name of the subscription, unique; used in logs, thread names and as the key of the checkpoints. Renaming it starts a new consumer. */
        private String name;

        /** The connection to consume through; default: the default connection. */
        private String connection;

        /** The Kinesis stream to consume. */
        private String stream;

        /** START_PROCESS, CORRELATE_MESSAGE or START_BY_MESSAGE. */
        private InboundAction action;

        /** The process to start (action START_PROCESS). */
        private String processDefinitionKey;

        /** The message to correlate or start (the other actions). */
        private String messageName;

        /** Tenant of the process or message; default none. */
        private String tenantId;

        /** Source of the business key, for example $.orderId. */
        private String businessKey;

        /** Correlation variables: name to source (action CORRELATE_MESSAGE). */
        private Map<String, String> correlationKeys = new LinkedHashMap<>();

        /** Process variables to set: name to source; default: the body as 'payload'. */
        private Map<String, String> variables = new LinkedHashMap<>();

        /** How the data is interpreted: JSON, TEXT or BASE64. */
        private BodyFormat bodyFormat = BodyFormat.JSON;

        /** Where a shard without checkpoint starts: LATEST (default) or EARLIEST. */
        private StartPosition startPosition = StartPosition.LATEST;

        /** The most records one read of a shard returns, 1 to 10000. */
        private int maxRecords = InboundSubscription.DEFAULT_MAX_RECORDS;

        /** The time between two reads of a shard, 200 ms to 1 minute. */
        private Duration pollInterval = InboundSubscription.DEFAULT_POLL_INTERVAL;

        /** Delay before the first retry of a failed record; it doubles up to maxRetryBackoff. */
        private Duration retryBackoff = InboundSubscription.DEFAULT_RETRY_BACKOFF;

        /** The longest delay between two attempts. */
        private Duration maxRetryBackoff = InboundSubscription.DEFAULT_MAX_RETRY_BACKOFF;

        /** Attempts before onFailure SKIP gives a record up. */
        private int maxAttempts = InboundSubscription.DEFAULT_MAX_ATTEMPTS;

        /** BLOCK (default: retry in place, nothing is lost) or SKIP (log, checkpoint, lose the record). */
        private FailureHandling onFailure = FailureHandling.BLOCK;

        /** The largest data blob in bytes that is handled, 1 to 10485760. */
        private long maxBodyBytes = InboundSubscription.DEFAULT_MAX_BODY_BYTES;

        /** The deepest nesting of a JSON body, 1 to 1000. */
        private int maxJsonDepth = InboundSubscription.DEFAULT_MAX_JSON_DEPTH;

        /** Drop a record whose instance a start route already started. */
        private boolean deduplicate = true;

        /** How long a node owns a shard without renewing it, 5 s to 10 min; at least three poll intervals. */
        private Duration leaseDuration = InboundSubscription.DEFAULT_LEASE_DURATION;

        /** How often the shard list is read again (resharding), 1 s to 1 h. */
        private Duration shardRefreshInterval = InboundSubscription.DEFAULT_SHARD_REFRESH_INTERVAL;

        /** How far before the node's clock the start time of a LATEST shard is put, 0 to 1 h. */
        private Duration clockSkewMargin = InboundSubscription.DEFAULT_CLOCK_SKEW_MARGIN;

        /** The most shards of the stream the consumer accepts, 1 to 1000. */
        private int maxShards = InboundSubscription.DEFAULT_MAX_SHARDS;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getConnection() {
            return connection;
        }

        public void setConnection(String connection) {
            this.connection = connection;
        }

        public String getStream() {
            return stream;
        }

        public void setStream(String stream) {
            this.stream = stream;
        }

        public InboundAction getAction() {
            return action;
        }

        public void setAction(InboundAction action) {
            this.action = action;
        }

        public String getProcessDefinitionKey() {
            return processDefinitionKey;
        }

        public void setProcessDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
        }

        public String getMessageName() {
            return messageName;
        }

        public void setMessageName(String messageName) {
            this.messageName = messageName;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getBusinessKey() {
            return businessKey;
        }

        public void setBusinessKey(String businessKey) {
            this.businessKey = businessKey;
        }

        public Map<String, String> getCorrelationKeys() {
            return correlationKeys;
        }

        public void setCorrelationKeys(Map<String, String> correlationKeys) {
            this.correlationKeys = correlationKeys;
        }

        public Map<String, String> getVariables() {
            return variables;
        }

        public void setVariables(Map<String, String> variables) {
            this.variables = variables;
        }

        public BodyFormat getBodyFormat() {
            return bodyFormat;
        }

        public void setBodyFormat(BodyFormat bodyFormat) {
            this.bodyFormat = bodyFormat;
        }

        public StartPosition getStartPosition() {
            return startPosition;
        }

        public void setStartPosition(StartPosition startPosition) {
            this.startPosition = startPosition;
        }

        public int getMaxRecords() {
            return maxRecords;
        }

        public void setMaxRecords(int maxRecords) {
            this.maxRecords = maxRecords;
        }

        public Duration getPollInterval() {
            return pollInterval;
        }

        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public Duration getRetryBackoff() {
            return retryBackoff;
        }

        public void setRetryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
        }

        public Duration getMaxRetryBackoff() {
            return maxRetryBackoff;
        }

        public void setMaxRetryBackoff(Duration maxRetryBackoff) {
            this.maxRetryBackoff = maxRetryBackoff;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public FailureHandling getOnFailure() {
            return onFailure;
        }

        public void setOnFailure(FailureHandling onFailure) {
            this.onFailure = onFailure;
        }

        public long getMaxBodyBytes() {
            return maxBodyBytes;
        }

        public void setMaxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
        }

        public int getMaxJsonDepth() {
            return maxJsonDepth;
        }

        public void setMaxJsonDepth(int maxJsonDepth) {
            this.maxJsonDepth = maxJsonDepth;
        }

        public boolean isDeduplicate() {
            return deduplicate;
        }

        public void setDeduplicate(boolean deduplicate) {
            this.deduplicate = deduplicate;
        }

        public Duration getLeaseDuration() {
            return leaseDuration;
        }

        public void setLeaseDuration(Duration leaseDuration) {
            this.leaseDuration = leaseDuration;
        }

        public Duration getShardRefreshInterval() {
            return shardRefreshInterval;
        }

        public void setShardRefreshInterval(Duration shardRefreshInterval) {
            this.shardRefreshInterval = shardRefreshInterval;
        }

        public Duration getClockSkewMargin() {
            return clockSkewMargin;
        }

        public void setClockSkewMargin(Duration clockSkewMargin) {
            this.clockSkewMargin = clockSkewMargin;
        }

        public int getMaxShards() {
            return maxShards;
        }

        public void setMaxShards(int maxShards) {
            this.maxShards = maxShards;
        }

        /** The builder's names of the settings a user sets here, as the properties spell them. */
        private static final List<String> SETTINGS = List.of(
                "stream",
                "processDefinitionKey",
                "messageName",
                "tenantId",
                "businessKey",
                "correlationKeys",
                "bodyFormat",
                "startPosition",
                "maxRecords",
                "pollInterval",
                "retryBackoff",
                "maxRetryBackoff",
                "maxAttempts",
                "onFailure",
                "maxBodyBytes",
                "maxJsonDepth",
                "deduplicate",
                "leaseDuration",
                "shardRefreshInterval",
                "clockSkewMargin",
                "maxShards");

        InboundSubscription toSubscription() {
            try {
                return build();
            } catch (IllegalArgumentException e) {
                // the builder names its settings in Java (maxRetryBackoff); the user wrote max-retry-backoff
                String message = e.getMessage();
                for (String setting : SETTINGS) {
                    message = message.replace(
                            setting, setting.replaceAll("([A-Z])", "-$1").toLowerCase(Locale.ROOT));
                }
                throw new IllegalArgumentException(message, e);
            }
        }

        private InboundSubscription build() {
            return InboundSubscription.builder(name).connection(connection).stream(stream)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .bodyFormat(bodyFormat)
                    .startPosition(startPosition)
                    .maxRecords(maxRecords)
                    .pollInterval(pollInterval)
                    .retryBackoff(retryBackoff)
                    .maxRetryBackoff(maxRetryBackoff)
                    .maxAttempts(maxAttempts)
                    .onFailure(onFailure)
                    .maxBodyBytes(maxBodyBytes)
                    .maxJsonDepth(maxJsonDepth)
                    .deduplicate(deduplicate)
                    .leaseDuration(leaseDuration)
                    .shardRefreshInterval(shardRefreshInterval)
                    .clockSkewMargin(clockSkewMargin)
                    .maxShards(maxShards)
                    .build();
        }
    }
}
