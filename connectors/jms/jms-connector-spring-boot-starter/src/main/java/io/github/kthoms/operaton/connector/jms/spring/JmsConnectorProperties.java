/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms.spring;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin;
import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.consumer.InboundAction;
import io.github.kthoms.operaton.connector.jms.consumer.JmsSubscription;
import io.github.kthoms.operaton.connector.jms.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.jms.consumer.ValueFormat;
import io.github.kthoms.operaton.connector.jms.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureMode;
import jakarta.jms.ConnectionFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.jms.*}; mapped onto the plugin, no logic. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.jms")
public class JmsConnectorProperties {

    /** Named brokers; optional with exactly one ConnectionFactory bean (it becomes the broker "default"). */
    private Map<String, Broker> brokers = new LinkedHashMap<>();

    /** The broker used when a task or subscription names none; optional when there is exactly one broker. */
    private String defaultBroker;

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (the reply body of the request delegate,
     * a message body or JSON field an inbound subscription maps to a variable) becomes a JSON object value (needs Spin
     * JSON). 2000 is the width of the engine's text column on Oracle, 4000 on the other databases. Anything else
     * stops the start.
     */
    private int stringVariableLimit = JmsConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Publisher publisher = new Publisher();
    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: messages that start processes or correlate messages. */
    private List<Subscription> subscriptions = new ArrayList<>();

    public Map<String, Broker> getBrokers() {
        return brokers;
    }

    public void setBrokers(Map<String, Broker> brokers) {
        this.brokers = brokers;
    }

    public String getDefaultBroker() {
        return defaultBroker;
    }

    public void setDefaultBroker(String defaultBroker) {
        this.defaultBroker = defaultBroker;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Publisher getPublisher() {
        return publisher;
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

    /** One broker: a ConnectionFactory bean and optional credentials. */
    public static class Broker {
        /** Name of the ConnectionFactory bean; optional when the application has exactly one. */
        private String connectionFactory;
        /** User for the connection; default: the factory's own credentials. */
        private String username;
        /** Password; never logged. */
        private String password;
        /** Pause between attempts of a consumer to reopen a lost connection. */
        private Duration recoveryInterval = BrokerConfig.DEFAULT_RECOVERY_INTERVAL;

        BrokerConfig toConfig(String name, ConnectionFactory factory) {
            return BrokerConfig.builder(name, factory)
                    .username(username)
                    .password(password)
                    .recoveryInterval(recoveryInterval)
                    .build();
        }

        public String getConnectionFactory() {
            return connectionFactory;
        }

        public void setConnectionFactory(String connectionFactory) {
            this.connectionFactory = connectionFactory;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public Duration getRecoveryInterval() {
            return recoveryInterval;
        }

        public void setRecoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
        }
    }

    /** Outbound side. */
    public static class Publisher {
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

        public DeliveryFailureMode getFailureMode() {
            return failureMode;
        }

        public void setFailureMode(DeliveryFailureMode failureMode) {
            this.failureMode = failureMode;
        }
    }

    /** Inbound side, common to all subscriptions. */
    public static class Consumer {
        /** How long stopping waits for the messages in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(15);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound subscription; see {@link JmsSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread names and the logs. */
        private String name;
        /** Broker to consume from; default: the default broker. */
        private String broker;
        /** Name of the queue or topic to consume. */
        private String destination;
        /** QUEUE or TOPIC. */
        private DestinationType destinationType = DestinationType.QUEUE;
        /** Name of the shared subscription (TOPIC only, required there). */
        private String subscriptionName;
        /** Durable topic subscription: the broker keeps the messages while no consumer runs. */
        private boolean durable = true;
        /** JMS message selector, for example {@code region = 'EU'}. */
        private String selector;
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
        private ValueFormat valueFormat = ValueFormat.JSON;
        /** Number of consumers (sessions and threads). */
        private int concurrency = 1;
        /** DEAD_LETTER or REJECT. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Dead-letter queue; default {@code <destination>.dlq}. */
        private String deadLetterQueue;
        /** Attempts of the engine call before the message is poison. */
        private int maxAttempts = 5;
        /** Largest message body accepted; a larger message is poison. */
        private long maxBodyBytes = JmsSubscription.DEFAULT_MAX_BODY_BYTES;
        /** Pause before the second attempt. */
        private Duration initialBackoff = Duration.ofSeconds(1);
        /** Factor applied to the pause for every further attempt. */
        private double backoffMultiplier = 2.0;
        /** Upper bound of the pause. */
        private Duration maxBackoff = Duration.ofSeconds(30);

        JmsSubscription toSubscription() {
            return JmsSubscription.builder(name)
                    .broker(broker)
                    .destination(destination)
                    .destinationType(destinationType)
                    .subscriptionName(subscriptionName)
                    .durable(durable)
                    .selector(selector)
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
                    .deadLetterQueue(deadLetterQueue)
                    .maxAttempts(maxAttempts)
                    .maxBodyBytes(maxBodyBytes)
                    .initialBackoff(initialBackoff)
                    .backoffMultiplier(backoffMultiplier)
                    .maxBackoff(maxBackoff)
                    .build();
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getBroker() {
            return broker;
        }

        public void setBroker(String broker) {
            this.broker = broker;
        }

        public String getDestination() {
            return destination;
        }

        public void setDestination(String destination) {
            this.destination = destination;
        }

        public DestinationType getDestinationType() {
            return destinationType;
        }

        public void setDestinationType(DestinationType destinationType) {
            this.destinationType = destinationType;
        }

        public String getSubscriptionName() {
            return subscriptionName;
        }

        public void setSubscriptionName(String subscriptionName) {
            this.subscriptionName = subscriptionName;
        }

        public boolean isDurable() {
            return durable;
        }

        public void setDurable(boolean durable) {
            this.durable = durable;
        }

        public String getSelector() {
            return selector;
        }

        public void setSelector(String selector) {
            this.selector = selector;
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

        public long getMaxBodyBytes() {
            return maxBodyBytes;
        }

        public void setMaxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
        }

        public Duration getInitialBackoff() {
            return initialBackoff;
        }

        public void setInitialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
        }

        public double getBackoffMultiplier() {
            return backoffMultiplier;
        }

        public void setBackoffMultiplier(double backoffMultiplier) {
            this.backoffMultiplier = backoffMultiplier;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }
    }
}
