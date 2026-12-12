/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.spring;

import io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundAction;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.pulsar.consumer.InitialPosition;
import io.github.kthoms.operaton.connector.pulsar.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.pulsar.consumer.SubscriptionKind;
import io.github.kthoms.operaton.connector.pulsar.consumer.ValueFormat;
import io.github.kthoms.operaton.connector.pulsar.producer.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.pulsar.*}; mapped onto the plugin, no logic. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.pulsar")
public class PulsarConnectorProperties {

    /** The broker service URL ({@code pulsar://host:6650}); the integration is only configured when set. */
    private String serviceUrl;

    /** A JWT for token authentication; optional, never logged. */
    private String authToken;

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (a payload or JSON field an inbound
     * subscription maps to a variable) becomes a JSON object value (needs Spin JSON). 2000 is the width of the
     * engine's text column on Oracle, 4000 on the other databases. Anything else stops the start.
     */
    private int stringVariableLimit = PulsarConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Client client = new Client();
    private final Producer producer = new Producer();
    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: messages that start processes or correlate messages. */
    private List<Subscription> subscriptions = new ArrayList<>();

    public String getServiceUrl() {
        return serviceUrl;
    }

    public void setServiceUrl(String serviceUrl) {
        this.serviceUrl = serviceUrl;
    }

    public String getAuthToken() {
        return authToken;
    }

    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Client getClient() {
        return client;
    }

    public Producer getProducer() {
        return producer;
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

    /** The Pulsar client. */
    public static class Client {
        /**
         * Further Pulsar client configuration, passed through: names of the fields of the client's configuration (for
         * example {@code tlsTrustCertsFilePath}, {@code operationTimeoutMs}).
         */
        private Map<String, String> properties = new LinkedHashMap<>();

        public Map<String, String> getProperties() {
            return properties;
        }

        public void setProperties(Map<String, String> properties) {
            this.properties = properties;
        }
    }

    /** Outbound side. */
    public static class Producer {
        /** Further Pulsar producer configuration, passed through (for example {@code compressionType}). */
        private Map<String, String> properties = new LinkedHashMap<>();
        /** How long a send waits for the broker's acknowledgement. */
        private Duration sendTimeout = Duration.ofSeconds(30);
        /**
         * LOG or THROW. For an after-commit message that cannot be queued (queue full or sender closed) THROW also
         * throws to the caller of the committed command; a send that fails on a sender thread is logged in both.
         */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;
        /** Threads that send AFTER_COMMIT messages (1-256); the committing engine thread only hands over. */
        private int threads = AfterCommitDispatcher.DEFAULT_THREADS;
        /** How many AFTER_COMMIT messages may wait for a sender thread (1-1000000). */
        private int queueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
        /** How long closing waits for queued and running AFTER_COMMIT sends (at most 5 minutes). */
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

        public Map<String, String> getProperties() {
            return properties;
        }

        public void setProperties(Map<String, String> properties) {
            this.properties = properties;
        }

        public Duration getSendTimeout() {
            return sendTimeout;
        }

        public void setSendTimeout(Duration sendTimeout) {
            this.sendTimeout = sendTimeout;
        }

        public DeliveryFailureMode getFailureMode() {
            return failureMode;
        }

        public void setFailureMode(DeliveryFailureMode failureMode) {
            this.failureMode = failureMode;
        }
    }

    /** Inbound side, common to all subscriptions. */
    public static class Consumer {
        /** How long stopping waits for the message in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(15);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound subscription; see {@link InboundSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread names, the default subscription name and the default dead-letter topic. */
        private String name;
        /** Topics to consume. */
        private List<String> topics = new ArrayList<>();
        /** Pulsar subscription name; default {@code operaton-<name>}. */
        private String subscriptionName;
        /** EXCLUSIVE, FAILOVER, SHARED or KEY_SHARED. */
        private SubscriptionKind subscriptionType = SubscriptionKind.SHARED;
        /** EARLIEST or LATEST: where a subscription that does not exist yet starts. */
        private InitialPosition initialPosition = InitialPosition.EARLIEST;
        /** START_PROCESS or CORRELATE_MESSAGE. */
        private InboundAction action;
        /** Process definition key (START_PROCESS). */
        private String processDefinitionKey;
        /** Message name (CORRELATE_MESSAGE). */
        private String messageName;
        /** Tenant of the process definition or the message. */
        private String tenantId;
        /** Source of the business key, for example {@code $.orderId}. */
        private String businessKey;
        /** Variable name to source: the target instance must have equal variables (CORRELATE_MESSAGE). */
        private Map<String, String> correlationKeys = new LinkedHashMap<>();
        /** Variable name to source of the variables to set; default {@code payload: value}. */
        private Map<String, String> variables = new LinkedHashMap<>();
        /** JSON or TEXT. */
        private ValueFormat valueFormat = ValueFormat.JSON;
        /** Number of consumers (threads). */
        private int concurrency = 1;
        /** DEAD_LETTER or SKIP. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Dead-letter topic; default {@code <name>.dlt}. */
        private String deadLetterTopic;
        /** Attempts of the engine call before the message is poison; 0 = without limit (a permanent failure then loops forever). */
        private int maxAttempts = InboundSubscription.DEFAULT_MAX_ATTEMPTS;
        /** Pause before the engine call of a failed message is redelivered. */
        private Duration retryBackoff = InboundSubscription.DEFAULT_RETRY_BACKOFF;
        /** How long one receive waits before the consumer checks whether it has to stop. */
        private Duration receiveTimeout = Duration.ofMillis(500);
        /** Further Pulsar consumer configuration of this subscription (field names of the consumer configuration). */
        private Map<String, String> properties = new LinkedHashMap<>();

        InboundSubscription toSubscription() {
            return InboundSubscription.builder(name)
                    .topics(topics)
                    .subscriptionName(subscriptionName)
                    .kind(subscriptionType)
                    .initialPosition(initialPosition)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .valueFormat(valueFormat)
                    .concurrency(concurrency)
                    .onPoison(onPoison)
                    .deadLetterTopic(deadLetterTopic)
                    .maxAttempts(maxAttempts)
                    .retryBackoff(retryBackoff)
                    .receiveTimeout(receiveTimeout)
                    .consumerProperties(properties)
                    .build();
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public List<String> getTopics() {
            return topics;
        }

        public void setTopics(List<String> topics) {
            this.topics = topics;
        }

        public String getSubscriptionName() {
            return subscriptionName;
        }

        public void setSubscriptionName(String subscriptionName) {
            this.subscriptionName = subscriptionName;
        }

        public SubscriptionKind getSubscriptionType() {
            return subscriptionType;
        }

        public void setSubscriptionType(SubscriptionKind subscriptionType) {
            this.subscriptionType = subscriptionType;
        }

        public InitialPosition getInitialPosition() {
            return initialPosition;
        }

        public void setInitialPosition(InitialPosition initialPosition) {
            this.initialPosition = initialPosition;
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

        public ValueFormat getValueFormat() {
            return valueFormat;
        }

        public void setValueFormat(ValueFormat valueFormat) {
            this.valueFormat = valueFormat;
        }

        public int getConcurrency() {
            return concurrency;
        }

        public void setConcurrency(int concurrency) {
            this.concurrency = concurrency;
        }

        public PoisonHandling getOnPoison() {
            return onPoison;
        }

        public void setOnPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
        }

        public String getDeadLetterTopic() {
            return deadLetterTopic;
        }

        public void setDeadLetterTopic(String deadLetterTopic) {
            this.deadLetterTopic = deadLetterTopic;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getRetryBackoff() {
            return retryBackoff;
        }

        public void setRetryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
        }

        public Duration getReceiveTimeout() {
            return receiveTimeout;
        }

        public void setReceiveTimeout(Duration receiveTimeout) {
            this.receiveTimeout = receiveTimeout;
        }

        public Map<String, String> getProperties() {
            return properties;
        }

        public void setProperties(Map<String, String> properties) {
            this.properties = properties;
        }
    }
}
