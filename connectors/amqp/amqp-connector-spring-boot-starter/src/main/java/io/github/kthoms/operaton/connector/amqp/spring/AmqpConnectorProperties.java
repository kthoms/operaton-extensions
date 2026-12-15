/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.spring;

import io.github.kthoms.operaton.connector.amqp.AmqpConnectorPlugin;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import io.github.kthoms.operaton.connector.amqp.consumer.InboundAction;
import io.github.kthoms.operaton.connector.amqp.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.amqp.consumer.ValueFormat;
import io.github.kthoms.operaton.connector.amqp.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.amqp.*}; mapped onto the plugin, no logic. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.amqp")
public class AmqpConnectorProperties {

    /**
     * The longest text an inbound message stores as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = AmqpConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named brokers; the integration is only configured when at least one is set. */
    private Map<String, Broker> brokers = new LinkedHashMap<>();

    /** The broker used when a task or subscription names none; optional when there is exactly one broker. */
    private String defaultBroker;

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

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public String getDefaultBroker() {
        return defaultBroker;
    }

    public void setDefaultBroker(String defaultBroker) {
        this.defaultBroker = defaultBroker;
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

    /** Connection settings of one broker. */
    public static class Broker {
        /** Host name; default {@code localhost}. Not combinable with {@code uri}. */
        private String host;
        /** Port; default 5672, or 5671 with TLS. */
        private Integer port;
        /** {@code amqp[s]://user:password@host:port/vhost}. Not combinable with the properties above and below. */
        private String uri;
        /** Virtual host; default {@code /}. */
        private String virtualHost;
        /** User; default {@code guest}. */
        private String username;
        /** Password; never logged. */
        private String password;
        /** TCP connect and handshake timeout. */
        private Duration connectionTimeout = Duration.ofSeconds(30);
        /** Heartbeat interval offered to the broker; zero disables. */
        private Duration heartbeat = Duration.ofSeconds(30);
        /** Pause between attempts to recover a lost connection. */
        private Duration recoveryInterval = Duration.ofSeconds(5);
        /** Wait for the publisher confirm. */
        private Duration confirmTimeout = BrokerConfig.DEFAULT_CONFIRM_TIMEOUT;

        private final Tls tls = new Tls();

        BrokerConfig toConfig(String name) {
            return BrokerConfig.builder(name)
                    .uri(uri)
                    .host(host)
                    .port(port)
                    .virtualHost(virtualHost)
                    .username(username)
                    .password(password)
                    .tls(tls.toTls())
                    .connectionTimeout(connectionTimeout)
                    .requestedHeartbeat(heartbeat)
                    .recoveryInterval(recoveryInterval)
                    .confirmTimeout(confirmTimeout)
                    .build();
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public Integer getPort() {
            return port;
        }

        public void setPort(Integer port) {
            this.port = port;
        }

        public String getUri() {
            return uri;
        }

        public void setUri(String uri) {
            this.uri = uri;
        }

        public String getVirtualHost() {
            return virtualHost;
        }

        public void setVirtualHost(String virtualHost) {
            this.virtualHost = virtualHost;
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

        public Duration getConnectionTimeout() {
            return connectionTimeout;
        }

        public void setConnectionTimeout(Duration connectionTimeout) {
            this.connectionTimeout = connectionTimeout;
        }

        public Duration getHeartbeat() {
            return heartbeat;
        }

        public void setHeartbeat(Duration heartbeat) {
            this.heartbeat = heartbeat;
        }

        public Duration getRecoveryInterval() {
            return recoveryInterval;
        }

        public void setRecoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
        }

        public Duration getConfirmTimeout() {
            return confirmTimeout;
        }

        public void setConfirmTimeout(Duration confirmTimeout) {
            this.confirmTimeout = confirmTimeout;
        }

        public Tls getTls() {
            return tls;
        }
    }

    /** TLS settings of one broker. */
    public static class Tls {
        /** Connect over TLS. */
        private boolean enabled;
        /** Check that the server certificate matches the host name. */
        private boolean verifyHostname = true;
        /** SSL context protocol. */
        private String protocol = "TLSv1.2";
        /** Trust store with the broker's CA; default: the JVM's. */
        private String trustStore;
        /** Password of the trust store; never logged. */
        private String trustStorePassword;
        /** Key store with the client certificate (mutual TLS). */
        private String keyStore;
        /** Password of the key store; never logged. */
        private String keyStorePassword;
        /** Store type of both stores. */
        private String storeType = "PKCS12";

        BrokerConfig.Tls toTls() {
            return new BrokerConfig.Tls(
                    enabled,
                    verifyHostname,
                    protocol,
                    trustStore,
                    trustStorePassword,
                    keyStore,
                    keyStorePassword,
                    storeType);
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isVerifyHostname() {
            return verifyHostname;
        }

        public void setVerifyHostname(boolean verifyHostname) {
            this.verifyHostname = verifyHostname;
        }

        public String getProtocol() {
            return protocol;
        }

        public void setProtocol(String protocol) {
            this.protocol = protocol;
        }

        public String getTrustStore() {
            return trustStore;
        }

        public void setTrustStore(String trustStore) {
            this.trustStore = trustStore;
        }

        public String getTrustStorePassword() {
            return trustStorePassword;
        }

        public void setTrustStorePassword(String trustStorePassword) {
            this.trustStorePassword = trustStorePassword;
        }

        public String getKeyStore() {
            return keyStore;
        }

        public void setKeyStore(String keyStore) {
            this.keyStore = keyStore;
        }

        public String getKeyStorePassword() {
            return keyStorePassword;
        }

        public void setKeyStorePassword(String keyStorePassword) {
            this.keyStorePassword = keyStorePassword;
        }

        public String getStoreType() {
            return storeType;
        }

        public void setStoreType(String storeType) {
            this.storeType = storeType;
        }
    }

    /** Outbound side. */
    public static class Publisher {
        /** What to do when an after-commit publish fails: LOG or THROW. */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;
        /** The sender threads of after-commit publishes. */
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
     * The bounded sender threads of after-commit publishes: the engine thread that commits only hands a send over, so
     * a broker that is down never holds an engine thread or database connection.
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
        /** How long stopping waits for the messages in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(15);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** A binding of the subscription's queue to an exchange. */
    public static class Binding {
        /** Exchange name. */
        private String exchange;
        /** Binding key; empty for fanout. */
        private String routingKey = "";
        /** direct, topic, fanout or headers: declare the exchange (durable); unset: it must exist. */
        private String exchangeType;

        public String getExchange() {
            return exchange;
        }

        public void setExchange(String exchange) {
            this.exchange = exchange;
        }

        public String getRoutingKey() {
            return routingKey;
        }

        public void setRoutingKey(String routingKey) {
            this.routingKey = routingKey;
        }

        public String getExchangeType() {
            return exchangeType;
        }

        public void setExchangeType(String exchangeType) {
            this.exchangeType = exchangeType;
        }
    }

    /** One inbound subscription; see {@link AmqpSubscription}. */
    public static class Subscription {
        /** Unique name, used for the consumer tags and the logs. */
        private String name;
        /** Broker to consume from; default: the default broker. */
        private String broker;
        /** Queue to consume. */
        private String queue;
        /** Declare the queue (durable) at startup; unset: it must exist. */
        private boolean declareQueue;
        /** Arguments of the declared queue, for example {@code x-queue-type}. */
        private Map<String, Object> queueArguments = new LinkedHashMap<>();
        /** Bindings of the queue to exchanges. */
        private List<Binding> bindings = new ArrayList<>();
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
        /** Number of consumer channels. */
        private int concurrency = 1;
        /** Unacknowledged messages per consumer channel. */
        private int prefetch = 10;
        /** DEAD_LETTER or REJECT. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Dead-letter exchange; empty is the default exchange. */
        private String deadLetterExchange;
        /** Dead-letter routing key; default {@code <queue>.dlq}. */
        private String deadLetterRoutingKey;
        /** Attempts of the engine call before the message is poison. */
        private int maxAttempts = 5;
        /** Pause before the second attempt. */
        private Duration initialBackoff = Duration.ofSeconds(1);
        /** Factor applied to the pause for every further attempt. */
        private double backoffMultiplier = 2.0;
        /** Upper bound of the pause. */
        private Duration maxBackoff = Duration.ofSeconds(30);

        AmqpSubscription toSubscription() {
            AmqpSubscription.Builder builder = AmqpSubscription.builder(name)
                    .broker(broker)
                    .queue(queue)
                    .declareQueue(declareQueue)
                    .queueArguments(queueArguments)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .valueFormat(valueFormat)
                    .concurrency(concurrency)
                    .prefetch(prefetch)
                    .onPoison(onPoison)
                    .deadLetterExchange(deadLetterExchange)
                    .deadLetterRoutingKey(deadLetterRoutingKey)
                    .maxAttempts(maxAttempts)
                    .initialBackoff(initialBackoff)
                    .backoffMultiplier(backoffMultiplier)
                    .maxBackoff(maxBackoff);
            bindings.forEach(b -> builder.bind(b.getExchange(), b.getRoutingKey(), b.getExchangeType()));
            return builder.build();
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

        public String getQueue() {
            return queue;
        }

        public void setQueue(String queue) {
            this.queue = queue;
        }

        public boolean isDeclareQueue() {
            return declareQueue;
        }

        public void setDeclareQueue(boolean declareQueue) {
            this.declareQueue = declareQueue;
        }

        public Map<String, Object> getQueueArguments() {
            return queueArguments;
        }

        public void setQueueArguments(Map<String, Object> queueArguments) {
            this.queueArguments = queueArguments;
        }

        public List<Binding> getBindings() {
            return bindings;
        }

        public void setBindings(List<Binding> bindings) {
            this.bindings = bindings;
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

        public int getPrefetch() {
            return prefetch;
        }

        public void setPrefetch(int prefetch) {
            this.prefetch = prefetch;
        }

        public PoisonHandling getOnPoison() {
            return onPoison;
        }

        public void setOnPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
        }

        public String getDeadLetterExchange() {
            return deadLetterExchange;
        }

        public void setDeadLetterExchange(String deadLetterExchange) {
            this.deadLetterExchange = deadLetterExchange;
        }

        public String getDeadLetterRoutingKey() {
            return deadLetterRoutingKey;
        }

        public void setDeadLetterRoutingKey(String deadLetterRoutingKey) {
            this.deadLetterRoutingKey = deadLetterRoutingKey;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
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
