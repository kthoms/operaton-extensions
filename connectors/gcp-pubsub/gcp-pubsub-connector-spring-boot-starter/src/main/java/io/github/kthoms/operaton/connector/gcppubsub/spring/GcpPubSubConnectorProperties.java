/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.spring;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionConfig;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundAction;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.PoisonHandling;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.gcp-pubsub.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.gcp-pubsub")
public class GcpPubSubConnectorProperties {

    /**
     * The longest text an inbound message or a delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = GcpConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Whether the integration is configured at all. */
    private boolean enabled = true;

    /** The connection used when a call or subscription names none; optional when exactly one is configured. */
    private String defaultConnection;

    /** The named Google Cloud connections (project, credentials, endpoint, TLS). */
    private Map<String, GcpConnectionConfig> connections = new LinkedHashMap<>();

    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: Pub/Sub messages that start processes or correlate messages. */
    private List<Subscription> subscriptions = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public String getDefaultConnection() {
        return defaultConnection;
    }

    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    public Map<String, GcpConnectionConfig> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, GcpConnectionConfig> connections) {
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
        /** The Google Cloud connection; default: the default connection. */
        private String connection;
        /** The pull subscription: a short name or projects/PROJECT/subscriptions/NAME. */
        private String subscription;
        /** START_PROCESS or CORRELATE_MESSAGE. */
        private InboundAction action;
        /** Process definition key (START_PROCESS). */
        private String processDefinitionKey;
        /** Message name (CORRELATE_MESSAGE). */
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
        /** Messages handled at the same time. */
        private int concurrency = 1;
        /** Most unacknowledged messages held by the subscriber. */
        private int maxOutstandingMessages = 100;
        /** Longest extension of the acknowledgement deadline of a message in progress. */
        private Duration maxAckExtension = Duration.ofMinutes(10);
        /** DROP, DEAD_LETTER or NACK; default DEAD_LETTER with a dead-letter topic, else DROP. */
        private PoisonHandling onPoison;
        /** The dead-letter topic for poison messages. */
        private String deadLetterTopic;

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

        public int getMaxOutstandingMessages() {
            return maxOutstandingMessages;
        }

        public void setMaxOutstandingMessages(int maxOutstandingMessages) {
            this.maxOutstandingMessages = maxOutstandingMessages;
        }

        public Duration getMaxAckExtension() {
            return maxAckExtension;
        }

        public void setMaxAckExtension(Duration maxAckExtension) {
            this.maxAckExtension = maxAckExtension;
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

        /**
         * @throws IllegalArgumentException when the subscription is invalid
         */
        InboundSubscription toSubscription() {
            return InboundSubscription.builder(name)
                    .connection(connection)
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
                    .maxOutstandingMessages(maxOutstandingMessages)
                    .maxAckExtension(maxAckExtension)
                    .onPoison(onPoison)
                    .deadLetterTopic(deadLetterTopic)
                    .build();
        }
    }
}
