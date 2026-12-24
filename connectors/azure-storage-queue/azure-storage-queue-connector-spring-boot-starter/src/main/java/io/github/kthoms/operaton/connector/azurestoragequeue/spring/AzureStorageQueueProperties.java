/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.spring;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueuePlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.PoisonHandling;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.QueueProcessConsumer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.azure-storage-queue.*}; they only map onto the plugin's settings, which
 * the plugin and the registry validate (CFG-2).
 */
@ConfigurationProperties(prefix = AzureStorageQueueProperties.PREFIX)
public class AzureStorageQueueProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.azure-storage-queue";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The connection used when a call or subscription names none; optional when exactly one is configured. */
    private String defaultConnection;

    /** The named Azure Queue Storage connections (account, credentials, limits). */
    private Map<String, QueueConnectionConfig> connections = new LinkedHashMap<>();

    /**
     * Longest text stored as a string variable, 1 to 4000; a longer text (a mapped inbound value, a received message) is
     * stored as a JSON object value, which needs Spin JSON. 2000 is the text column on Oracle; on the other databases you
     * may raise it to 4000.
     */
    private int stringVariableLimit = QueueConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: queue messages that start processes or correlate messages. */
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

    public Map<String, QueueConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, QueueConnectionConfig> connections) {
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

    /**
     * Maps the properties onto a new plugin without a ready registry; the values are only copied, validation is the
     * plugin's.
     *
     * @return the plugin
     */
    public AzureStorageQueuePlugin toPlugin() {
        AzureStorageQueuePlugin plugin = new AzureStorageQueuePlugin();
        plugin.setConnections(connections);
        plugin.setDefaultConnection(defaultConnection);
        plugin.setStringVariableLimit(stringVariableLimit);
        plugin.setSubscriptions(
                subscriptions.stream().map(Subscription::toSubscription).toList());
        plugin.setShutdownTimeout(consumer.getShutdownTimeout());
        return plugin;
    }

    /** Inbound side, common to all subscriptions. */
    public static class Consumer {
        /** How long stopping waits for the message in progress, 1 millisecond to 10 minutes. */
        private Duration shutdownTimeout = QueueProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT;

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound subscription; see {@link InboundSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread names and the log. */
        private String name;
        /** The connection; default: the default connection. */
        private String connection;
        /** The queue to receive from. */
        private String queue;
        /** START_PROCESS, CORRELATE_MESSAGE or START_BY_MESSAGE. */
        private InboundAction action;
        /** Process definition key (START_PROCESS). */
        private String processDefinitionKey;
        /** Message name (CORRELATE_MESSAGE, START_BY_MESSAGE). */
        private String messageName;
        /** Tenant id of the process definition or the correlation target. */
        private String tenantId;
        /** Source expression of the business key. */
        private String businessKey;
        /** Correlation keys: variable name to source expression (CORRELATE_MESSAGE). */
        private Map<String, String> correlationKeys = new LinkedHashMap<>();
        /** Process variables: name to source expression; default payload=body. */
        private Map<String, String> variables = new LinkedHashMap<>();
        /** JSON or TEXT. */
        private BodyFormat bodyFormat = BodyFormat.JSON;
        /** Polling threads, 1 to 64. */
        private int concurrency = 1;
        /** Messages one receive asks for, 1 to 32. */
        private int batchSize = 10;
        /** How long a received message is invisible to other consumers, 1 second to 7 days. */
        private Duration visibilityTimeout = InboundSubscription.DEFAULT_VISIBILITY_TIMEOUT;
        /** How long a poller waits after an empty receive, 10 milliseconds to 5 minutes. */
        private Duration pollInterval = InboundSubscription.DEFAULT_POLL_INTERVAL;
        /** After how long the message of a failed engine call is visible again, 0 to 7 days. */
        private Duration retryBackoff = InboundSubscription.DEFAULT_RETRY_BACKOFF;
        /** A message received more often than this is poison, 1 to 1000. */
        private int maxDequeueCount = 5;
        /** POISON_QUEUE or DROP. */
        private PoisonHandling onPoison = PoisonHandling.POISON_QUEUE;
        /** The poison queue; default <queue>-poison. */
        private String poisonQueue;
        /** The deepest JSON nesting of a body that is read, 1 to 1000. */
        private int maxJsonDepth = InboundSubscription.DEFAULT_MAX_JSON_DEPTH;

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

        public String getQueue() {
            return queue;
        }

        public void setQueue(String queue) {
            this.queue = queue;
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

        public int getConcurrency() {
            return concurrency;
        }

        public void setConcurrency(int concurrency) {
            this.concurrency = concurrency;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public Duration getVisibilityTimeout() {
            return visibilityTimeout;
        }

        public void setVisibilityTimeout(Duration visibilityTimeout) {
            this.visibilityTimeout = visibilityTimeout;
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

        public int getMaxDequeueCount() {
            return maxDequeueCount;
        }

        public void setMaxDequeueCount(int maxDequeueCount) {
            this.maxDequeueCount = maxDequeueCount;
        }

        public PoisonHandling getOnPoison() {
            return onPoison;
        }

        public void setOnPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
        }

        public String getPoisonQueue() {
            return poisonQueue;
        }

        public void setPoisonQueue(String poisonQueue) {
            this.poisonQueue = poisonQueue;
        }

        public int getMaxJsonDepth() {
            return maxJsonDepth;
        }

        public void setMaxJsonDepth(int maxJsonDepth) {
            this.maxJsonDepth = maxJsonDepth;
        }

        /**
         * @throws IllegalArgumentException when the subscription is invalid
         */
        InboundSubscription toSubscription() {
            return InboundSubscription.builder(name)
                    .connection(connection)
                    .queue(queue)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .bodyFormat(bodyFormat)
                    .concurrency(concurrency)
                    .batchSize(batchSize)
                    .visibilityTimeout(visibilityTimeout)
                    .pollInterval(pollInterval)
                    .retryBackoff(retryBackoff)
                    .maxDequeueCount(maxDequeueCount)
                    .onPoison(onPoison)
                    .poisonQueue(poisonQueue)
                    .maxJsonDepth(maxJsonDepth)
                    .build();
        }
    }
}
