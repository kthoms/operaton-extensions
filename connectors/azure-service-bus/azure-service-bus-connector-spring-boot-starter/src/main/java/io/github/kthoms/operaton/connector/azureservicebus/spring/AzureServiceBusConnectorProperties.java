/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.spring;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionConfig;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundAction;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.PoisonHandling;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.azure-service-bus.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.azure-service-bus")
public class AzureServiceBusConnectorProperties {

    /** Whether the integration is configured at all. */
    private boolean enabled = true;

    /** The connection used when a call or subscription names none; optional when exactly one is configured. */
    private String defaultConnection;

    /** The named Azure Service Bus connections (namespace, credentials, timeouts). */
    private Map<String, AzureConnectionConfig> connections = new LinkedHashMap<>();

    /**
     * Longest text stored as a string variable, 1 to 4000; a longer text (a mapped inbound value, the message id the
     * delegate writes) is stored as a JSON object value, which needs Spin JSON. 2000 is the text column on Oracle; on
     * the other databases you may raise it to 4000.
     */
    private int stringVariableLimit = AzureConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: Service Bus messages that start processes or correlate messages. */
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

    /** One inbound subscription; see {@link InboundSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread names and the log. */
        private String name;
        /** The Azure Service Bus connection; default: the default connection. */
        private String connection;
        /** The queue to receive from (instead of topic and subscription). */
        private String queue;
        /** The topic of the subscription to receive from. */
        private String topic;
        /** The subscription of the topic. */
        private String subscription;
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
        /** Messages handled at the same time; must stay 1 for a session-enabled entity (use maxConcurrentSessions). */
        private int concurrency = 1;
        /** Messages the client fetches ahead of the handlers. */
        private int prefetchCount = 0;
        /** Longest renewal of the lock of a message in progress; zero disables the renewal. */
        private Duration maxLockRenewal = Duration.ofMinutes(5);
        /** How long the message of a failed engine call is held before it is abandoned; at most maxLockRenewal. */
        private Duration retryBackoff = InboundSubscription.DEFAULT_RETRY_BACKOFF;
        /** Whether the entity requires sessions. */
        private boolean sessions = false;
        /** Sessions served at the same time (needs sessions=true). */
        private int maxConcurrentSessions = 1;
        /** DEAD_LETTER, DROP or ABANDON. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Largest message body accepted, in bytes; a larger message is poison and is not decoded. */
        private long maxBodyBytes = InboundSubscription.DEFAULT_MAX_BODY_BYTES;

        public long getMaxBodyBytes() {
            return maxBodyBytes;
        }

        public void setMaxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
        }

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

        public String getTopic() {
            return topic;
        }

        public void setTopic(String topic) {
            this.topic = topic;
        }

        public String getSubscription() {
            return subscription;
        }

        public void setSubscription(String subscription) {
            this.subscription = subscription;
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

        public int getPrefetchCount() {
            return prefetchCount;
        }

        public void setPrefetchCount(int prefetchCount) {
            this.prefetchCount = prefetchCount;
        }

        public Duration getMaxLockRenewal() {
            return maxLockRenewal;
        }

        public void setMaxLockRenewal(Duration maxLockRenewal) {
            this.maxLockRenewal = maxLockRenewal;
        }

        public Duration getRetryBackoff() {
            return retryBackoff;
        }

        public void setRetryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
        }

        public boolean isSessions() {
            return sessions;
        }

        public void setSessions(boolean sessions) {
            this.sessions = sessions;
        }

        public int getMaxConcurrentSessions() {
            return maxConcurrentSessions;
        }

        public void setMaxConcurrentSessions(int maxConcurrentSessions) {
            this.maxConcurrentSessions = maxConcurrentSessions;
        }

        public PoisonHandling getOnPoison() {
            return onPoison;
        }

        public void setOnPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
        }

        /**
         * Retired: a mapped text over the limit is no longer poison but stored as a JSON object value. Refuses the old
         * property so that it is not ignored silently.
         *
         * @throws IllegalArgumentException always
         */
        public void setMaxVariableLength(int maxVariableLength) {
            throw new IllegalArgumentException("subscriptions[].max-variable-length was replaced by the setting"
                    + " operaton.extensions.connector.azure-service-bus.string-variable-limit (1 to 4000, default"
                    + " 2000): a longer text is no longer poison but stored as a JSON object value, which needs Spin"
                    + " JSON; remove max-variable-length from the subscriptions");
        }

        /**
         * @throws IllegalArgumentException when the subscription is invalid
         */
        InboundSubscription toSubscription() {
            return InboundSubscription.builder(name)
                    .connection(connection)
                    .queue(queue)
                    .topic(topic)
                    .subscription(subscription)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .bodyFormat(bodyFormat)
                    .concurrency(concurrency)
                    .prefetchCount(prefetchCount)
                    .maxLockRenewal(maxLockRenewal)
                    .retryBackoff(retryBackoff)
                    .sessions(sessions)
                    .maxConcurrentSessions(maxConcurrentSessions)
                    .onPoison(onPoison)
                    .maxBodyBytes(maxBodyBytes)
                    .build();
        }
    }
}
