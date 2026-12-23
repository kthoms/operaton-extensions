/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.spring;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionConfig;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.FailureHandling;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundAction;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.StartPosition;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.azure-eventhubs.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.azure-eventhubs")
public class AzureEventHubsConnectorProperties {

    /** Whether the integration is configured at all. */
    private boolean enabled = true;

    /** The connection used when a call or subscription names none; optional when exactly one is configured. */
    private String defaultConnection;

    /** The named Azure Event Hubs connections (namespace, credentials, timeouts). */
    private Map<String, AzureConnectionConfig> connections = new LinkedHashMap<>();

    /**
     * Longest text stored as a string variable, 1 to 4000; a longer text (a mapped inbound value, the message id the
     * delegate writes) is stored as a JSON object value, which needs Spin JSON. 2000 is the text column on Oracle; on
     * the other databases you may raise it to 4000.
     */
    private int stringVariableLimit = AzureConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: events that start processes or correlate messages. */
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

    public Map<String, AzureConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, AzureConnectionConfig> connections) {
        this.connections = connections;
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

    /** Inbound side, common to all subscriptions. */
    public static class Consumer {
        /** How long stopping waits for the message in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(30);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound route; see the README. */
    public static class Subscription {

        /** Name of the subscription, unique; used in logs and thread names. */
        private String name;

        /** The connection to consume through; default: the default connection. */
        private String connection;

        /** The event hub to consume. */
        private String eventHub;

        /** The consumer group, default $Default. */
        private String consumerGroup = InboundSubscription.DEFAULT_CONSUMER_GROUP;

        /** The blob container for this route's checkpoints; default: the one of the connection. */
        private String checkpointContainer;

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

        /** How the body is interpreted: JSON or TEXT. */
        private BodyFormat bodyFormat = BodyFormat.JSON;

        /** Where a partition without checkpoint starts: LATEST (default) or EARLIEST. */
        private StartPosition startPosition = StartPosition.LATEST;

        /** The most events of one processing round, which is checkpointed together. */
        private int maxBatchSize = InboundSubscription.DEFAULT_MAX_BATCH_SIZE;

        /** How long a round waits for a full batch. */
        private Duration maxWaitTime = InboundSubscription.DEFAULT_MAX_WAIT_TIME;

        /** The client's prefetch count, 0 to 8000; 0 keeps the client's default (500). */
        private int prefetchCount = 0;

        /** Delay before the first retry of a failed event; it doubles up to maxRetryBackoff. */
        private Duration retryBackoff = InboundSubscription.DEFAULT_RETRY_BACKOFF;

        /** The longest delay between two attempts. */
        private Duration maxRetryBackoff = InboundSubscription.DEFAULT_MAX_RETRY_BACKOFF;

        /** Attempts before onFailure SKIP skips an event. */
        private int maxAttempts = InboundSubscription.DEFAULT_MAX_ATTEMPTS;

        /** BLOCK (default: retry in place, nothing is lost) or SKIP (log, checkpoint, lose the event). */
        private FailureHandling onFailure = FailureHandling.BLOCK;

        /** The largest event body in bytes that is handled, 1 to 1048576 (1 MiB, the largest event Event Hubs accepts). */
        private long maxBodyBytes = InboundSubscription.DEFAULT_MAX_BODY_BYTES;

        /** Drop an event whose instance a start route already started. */
        private boolean deduplicate = true;

        /** How often the consumers of the group rebalance; default the client's (10 s). */
        private Duration loadBalancingInterval;

        /** How long a partition stays owned without update; default the client's (30 s). */
        private Duration ownershipExpiration;

        /** The longest storing the checkpoint of a round may take, 1s to 10m; a slower one fails the round. */
        private Duration checkpointTimeout = InboundSubscription.DEFAULT_CHECKPOINT_TIMEOUT;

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

        public String getEventHub() {
            return eventHub;
        }

        public void setEventHub(String eventHub) {
            this.eventHub = eventHub;
        }

        public String getConsumerGroup() {
            return consumerGroup;
        }

        public void setConsumerGroup(String consumerGroup) {
            this.consumerGroup = consumerGroup;
        }

        public String getCheckpointContainer() {
            return checkpointContainer;
        }

        public void setCheckpointContainer(String checkpointContainer) {
            this.checkpointContainer = checkpointContainer;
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

        public int getMaxBatchSize() {
            return maxBatchSize;
        }

        public void setMaxBatchSize(int maxBatchSize) {
            this.maxBatchSize = maxBatchSize;
        }

        public Duration getMaxWaitTime() {
            return maxWaitTime;
        }

        public void setMaxWaitTime(Duration maxWaitTime) {
            this.maxWaitTime = maxWaitTime;
        }

        public int getPrefetchCount() {
            return prefetchCount;
        }

        public void setPrefetchCount(int prefetchCount) {
            this.prefetchCount = prefetchCount;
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

        public boolean isDeduplicate() {
            return deduplicate;
        }

        public void setDeduplicate(boolean deduplicate) {
            this.deduplicate = deduplicate;
        }

        public Duration getLoadBalancingInterval() {
            return loadBalancingInterval;
        }

        public void setLoadBalancingInterval(Duration loadBalancingInterval) {
            this.loadBalancingInterval = loadBalancingInterval;
        }

        public Duration getOwnershipExpiration() {
            return ownershipExpiration;
        }

        public void setOwnershipExpiration(Duration ownershipExpiration) {
            this.ownershipExpiration = ownershipExpiration;
        }

        public Duration getCheckpointTimeout() {
            return checkpointTimeout;
        }

        public void setCheckpointTimeout(Duration checkpointTimeout) {
            this.checkpointTimeout = checkpointTimeout;
        }

        /** The builder's names of the settings a user sets here, as the properties spell them. */
        private static final List<String> SETTINGS = List.of(
                "eventHub",
                "consumerGroup",
                "checkpointContainer",
                "processDefinitionKey",
                "messageName",
                "tenantId",
                "businessKey",
                "correlationKeys",
                "bodyFormat",
                "startPosition",
                "maxBatchSize",
                "maxWaitTime",
                "prefetchCount",
                "retryBackoff",
                "maxRetryBackoff",
                "maxAttempts",
                "onFailure",
                "maxBodyBytes",
                "loadBalancingInterval",
                "ownershipExpiration",
                "checkpointTimeout");

        InboundSubscription toSubscription() {
            try {
                return build();
            } catch (IllegalArgumentException e) {
                // the builder names its settings in Java (maxRetryBackoff); the user wrote max-retry-backoff
                String message = e.getMessage();
                for (String setting : SETTINGS) {
                    message = message.replace(
                            setting, setting.replaceAll("([A-Z])", "-$1").toLowerCase(java.util.Locale.ROOT));
                }
                throw new IllegalArgumentException(message, e);
            }
        }

        private InboundSubscription build() {
            return InboundSubscription.builder(name)
                    .connection(connection)
                    .eventHub(eventHub)
                    .consumerGroup(consumerGroup)
                    .checkpointContainer(checkpointContainer)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .bodyFormat(bodyFormat)
                    .startPosition(startPosition)
                    .maxBatchSize(maxBatchSize)
                    .maxWaitTime(maxWaitTime)
                    .prefetchCount(prefetchCount)
                    .retryBackoff(retryBackoff)
                    .maxRetryBackoff(maxRetryBackoff)
                    .maxAttempts(maxAttempts)
                    .onFailure(onFailure)
                    .maxBodyBytes(maxBodyBytes)
                    .deduplicate(deduplicate)
                    .loadBalancingInterval(loadBalancingInterval)
                    .ownershipExpiration(ownershipExpiration)
                    .checkpointTimeout(checkpointTimeout)
                    .build();
        }
    }
}
