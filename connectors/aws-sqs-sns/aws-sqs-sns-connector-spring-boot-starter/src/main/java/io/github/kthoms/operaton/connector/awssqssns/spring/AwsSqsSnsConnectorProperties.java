/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.spring;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundAction;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.inbound.MessageEnvelope;
import io.github.kthoms.operaton.connector.awssqssns.inbound.PoisonHandling;
import io.github.kthoms.operaton.connector.awssqssns.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.aws-sqs-sns.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.aws-sqs-sns")
public class AwsSqsSnsConnectorProperties {

    /**
     * The longest text an inbound message or a delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = AwsConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Whether the integration is configured at all. */
    private boolean enabled = true;

    /** The connection used when a call or subscription names none; optional when exactly one is configured. */
    private String defaultConnection;

    /** The named AWS connections (region, endpoint, credentials). */
    private Map<String, AwsConnectionConfig> connections = new LinkedHashMap<>();

    private final Delivery delivery = new Delivery();
    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: SQS messages that start processes or correlate messages. */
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

    /** Outbound side. */
    public static class Delivery {
        /** What to do when an after-commit send fails: LOG or THROW. */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;
        /** The sender threads of after-commit sends. */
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
     * The bounded sender threads of after-commit sends: the engine thread that commits only hands a send over, so
     * a AWS that is down never holds an engine thread or database connection.
     */
    public static class AfterCommit {
        /** Number of sender threads, 1 to 256. With more than one, the order of the sends is not defined. */
        private int threads = AfterCommitDispatcher.DEFAULT_THREADS;
        /** How many sends may wait for a free thread, 1 to 1,000,000; a full queue is reported to the failure handler. */
        private int queueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
        /** How long stopping waits for queued and running sends, at most five minutes; the rest is reported. */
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
        /** How long stopping waits for the poll and message in progress. */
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
        /** The AWS connection; default: the default connection. */
        private String connection;
        /** The queue to poll: a name or a URL. */
        private String queue;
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
        /** Variable name to source of the variables to set; default {@code payload: body}. */
        private Map<String, String> variables = new LinkedHashMap<>();
        /** JSON or TEXT. */
        private BodyFormat bodyFormat = BodyFormat.JSON;
        /** RAW or SNS (the notification SNS wraps the message in without raw message delivery). */
        private MessageEnvelope envelope = MessageEnvelope.RAW;
        /** Number of polling threads. */
        private int concurrency = 1;
        /** Most messages per receive call, 1 to 10. */
        private int maxMessages = 10;
        /** Long-poll wait of one receive call, whole seconds from 0 to 20. */
        private Duration waitTime = Duration.ofSeconds(20);
        /** Visibility timeout of received messages; default: the queue's setting. */
        private Duration visibilityTimeout;
        /** DELETE or DEAD_LETTER; default DEAD_LETTER when a dead-letter queue is set, else DELETE. */
        private PoisonHandling onPoison;
        /** Dead-letter queue (name or URL) for poison messages. */
        private String deadLetterQueue;
        /** Receives of a message before it is poison; 0 = without limit (rely on the queue's redrive policy). */
        private int maxAttempts = 0;
        /** How long a message whose engine call failed stays invisible before it is received again. */
        private Duration retryBackoff = Duration.ofSeconds(5);
        /** Pause of a poller after a failed receive call. */
        private Duration errorBackoff = Duration.ofSeconds(5);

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
                    .envelope(envelope)
                    .concurrency(concurrency)
                    .maxMessages(maxMessages)
                    .waitTime(waitTime)
                    .visibilityTimeout(visibilityTimeout)
                    .onPoison(onPoison)
                    .deadLetterQueue(deadLetterQueue)
                    .maxAttempts(maxAttempts)
                    .retryBackoff(retryBackoff)
                    .errorBackoff(errorBackoff)
                    .build();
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

        public MessageEnvelope getEnvelope() {
            return envelope;
        }

        public void setEnvelope(MessageEnvelope envelope) {
            this.envelope = envelope;
        }

        public int getConcurrency() {
            return concurrency;
        }

        public void setConcurrency(int concurrency) {
            this.concurrency = concurrency;
        }

        public int getMaxMessages() {
            return maxMessages;
        }

        public void setMaxMessages(int maxMessages) {
            this.maxMessages = maxMessages;
        }

        public Duration getWaitTime() {
            return waitTime;
        }

        public void setWaitTime(Duration waitTime) {
            this.waitTime = waitTime;
        }

        public Duration getVisibilityTimeout() {
            return visibilityTimeout;
        }

        public void setVisibilityTimeout(Duration visibilityTimeout) {
            this.visibilityTimeout = visibilityTimeout;
        }

        public PoisonHandling getOnPoison() {
            return onPoison;
        }

        public void setOnPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
        }

        public String getDeadLetterQueue() {
            return deadLetterQueue;
        }

        public void setDeadLetterQueue(String deadLetterQueue) {
            this.deadLetterQueue = deadLetterQueue;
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

        public Duration getErrorBackoff() {
            return errorBackoff;
        }

        public void setErrorBackoff(Duration errorBackoff) {
            this.errorBackoff = errorBackoff;
        }
    }
}
