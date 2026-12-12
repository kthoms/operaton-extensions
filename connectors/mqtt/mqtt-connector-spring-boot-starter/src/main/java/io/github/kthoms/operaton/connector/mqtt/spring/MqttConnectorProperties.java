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
package io.github.kthoms.operaton.connector.mqtt.spring;

import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.consumer.InboundAction;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import io.github.kthoms.operaton.connector.mqtt.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.mqtt.consumer.RetainedHandling;
import io.github.kthoms.operaton.connector.mqtt.consumer.ValueFormat;
import io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.mqtt.*}; mapped onto the plugin, no logic. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.mqtt")
public class MqttConnectorProperties {

    /** Named brokers; at least one enables the connector. */
    private Map<String, Broker> brokers = new LinkedHashMap<>();

    /** The broker used when a task or subscription names none; optional when there is exactly one broker. */
    private String defaultBroker;

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (a payload or JSON field an inbound
     * subscription maps to a variable) becomes a JSON object value (needs Spin JSON). 2000 is the width of the
     * engine's text column on Oracle, 4000 on the other databases. Anything else stops the start.
     */
    private int stringVariableLimit = MqttConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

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

    /** One broker: where it is, how to connect and the timeouts. */
    public static class Broker {
        /** Host name or address of the broker (required). */
        private String host;
        /** TCP port; default 1883, or 8883 with TLS. */
        private Integer port;
        /** TLS settings; the server certificate and its host name are always verified. */
        private final Tls tls = new Tls();
        /** V5 (default) or V3_1_1. */
        private MqttVersion version = MqttVersion.V5;
        /** User name; default: anonymous. */
        private String username;
        /** Password; never logged. */
        private String password;
        /** Prefix of the client identifiers; use a different one on every engine node. */
        private String clientIdPrefix = BrokerConfig.DEFAULT_CLIENT_ID_PREFIX;
        /** How long connecting and subscribing may take. */
        private Duration connectTimeout = BrokerConfig.DEFAULT_CONNECT_TIMEOUT;
        /** How long a publish may wait for the broker's acknowledgement. */
        private Duration publishTimeout = BrokerConfig.DEFAULT_PUBLISH_TIMEOUT;
        /** MQTT keep alive interval. */
        private Duration keepAlive = BrokerConfig.DEFAULT_KEEP_ALIVE;
        /** How long the broker keeps the session of a subscription while disconnected (MQTT 5). */
        private Duration sessionExpiry = BrokerConfig.DEFAULT_SESSION_EXPIRY;
        /** Pause between attempts of a consumer to reconnect. */
        private Duration recoveryInterval = BrokerConfig.DEFAULT_RECOVERY_INTERVAL;

        BrokerConfig toConfig(String name) {
            BrokerConfig.Builder builder = BrokerConfig.builder(name, host)
                    .tls(tls.toTls())
                    .version(version)
                    .username(username)
                    .password(password)
                    .clientIdPrefix(clientIdPrefix)
                    .connectTimeout(connectTimeout)
                    .publishTimeout(publishTimeout)
                    .keepAlive(keepAlive)
                    .sessionExpiry(sessionExpiry)
                    .recoveryInterval(recoveryInterval);
            if (port != null) {
                builder.port(port);
            }
            return builder.build();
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

        public Tls getTls() {
            return tls;
        }

        public MqttVersion getVersion() {
            return version;
        }

        public void setVersion(MqttVersion version) {
            this.version = version;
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

        public String getClientIdPrefix() {
            return clientIdPrefix;
        }

        public void setClientIdPrefix(String clientIdPrefix) {
            this.clientIdPrefix = clientIdPrefix;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getPublishTimeout() {
            return publishTimeout;
        }

        public void setPublishTimeout(Duration publishTimeout) {
            this.publishTimeout = publishTimeout;
        }

        public Duration getKeepAlive() {
            return keepAlive;
        }

        public void setKeepAlive(Duration keepAlive) {
            this.keepAlive = keepAlive;
        }

        public Duration getSessionExpiry() {
            return sessionExpiry;
        }

        public void setSessionExpiry(Duration sessionExpiry) {
            this.sessionExpiry = sessionExpiry;
        }

        public Duration getRecoveryInterval() {
            return recoveryInterval;
        }

        public void setRecoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
        }
    }

    /** TLS settings of one broker. */
    public static class Tls {
        /** Connect over TLS. */
        private boolean enabled;
        /** PEM file with the CA certificate(s) that sign the server certificate; default: the JVM trust store. Not combinable with trust-store. */
        private String caCertificate;
        /** Trust store (alternative to ca-certificate). */
        private String trustStore;
        /** Password of the trust store; never logged. */
        private String trustStorePassword;
        /** Key store with the client certificate and key (mutual TLS, for example AWS IoT Core). */
        private String keyStore;
        /** Password of the key store and its key; never logged. */
        private String keyStorePassword;
        /** Store type of both stores: PKCS12 (default) or JKS. */
        private String storeType = BrokerConfig.Tls.DEFAULT_STORE_TYPE;

        BrokerConfig.Tls toTls() {
            return new BrokerConfig.Tls(
                    enabled, caCertificate, trustStore, trustStorePassword, keyStore, keyStorePassword, storeType);
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getCaCertificate() {
            return caCertificate;
        }

        public void setCaCertificate(String caCertificate) {
            this.caCertificate = caCertificate;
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
        /**
         * LOG or THROW. For an after-commit message that cannot be queued (queue full or sender closed) THROW also
         * throws to the caller of the committed command; a publish that fails on a sender thread is logged in both.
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
        /** How long stopping waits for the message in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(15);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound subscription; see {@link MqttSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread name, the client identifier and the logs. */
        private String name;
        /** Broker to consume from; default: the default broker. */
        private String broker;
        /** Topic filter with + and # wildcards, for example {@code sensors/+/reading}; {@code $share/<group>/<filter>} for an MQTT 5 shared subscription. */
        private String topicFilter;
        /** QoS the subscription asks for: 0, 1 or 2. */
        private int qos = 1;
        /** Discard the broker's session at every connect: no message is kept while the engine is down. */
        private boolean cleanStart = false;
        /** START_PROCESS or CORRELATE_MESSAGE. */
        private InboundAction action;
        /** Process definition key (START_PROCESS). */
        private String processDefinitionKey;
        /** Message name (CORRELATE_MESSAGE). */
        private String messageName;
        /** Tenant of the process definition or the message. */
        private String tenantId;
        /** Source of the business key, for example {@code $.readingId}. */
        private String businessKey;
        /** Variable name to source: the target instance must have equal variables (CORRELATE_MESSAGE). */
        private Map<String, String> correlationKeys = new LinkedHashMap<>();
        /** Variable name to source of the variables to set; default {@code payload: body}. */
        private Map<String, String> variables = new LinkedHashMap<>();
        /** JSON or TEXT. */
        private ValueFormat valueFormat = ValueFormat.JSON;
        /** IGNORE (default) or PROCESS the retained messages the broker sends on subscribing. */
        private RetainedHandling retainedMessages = RetainedHandling.IGNORE;
        /** DEAD_LETTER or DISCARD. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Dead-letter topic; default {@code deadletter/<name>}. */
        private String deadLetterTopic;
        /** Attempts of the engine call before the message is poison. */
        private int maxAttempts = 5;
        /** Largest payload accepted; a larger message is poison. */
        private long maxBodyBytes = MqttSubscription.DEFAULT_MAX_BODY_BYTES;
        /** Messages that may wait for the worker before the client stops reading. */
        private int prefetch = MqttSubscription.DEFAULT_PREFETCH;
        /** Pause before the second attempt. */
        private Duration initialBackoff = Duration.ofSeconds(1);
        /** Factor applied to the pause for every further attempt. */
        private double backoffMultiplier = 2.0;
        /** Upper bound of the pause. */
        private Duration maxBackoff = Duration.ofSeconds(30);

        MqttSubscription toSubscription() {
            return MqttSubscription.builder(name)
                    .broker(broker)
                    .topicFilter(topicFilter)
                    .qos(QosLevel.of(qos))
                    .cleanStart(cleanStart)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .valueFormat(valueFormat)
                    .retainedMessages(retainedMessages)
                    .onPoison(onPoison)
                    .deadLetterTopic(deadLetterTopic)
                    .maxAttempts(maxAttempts)
                    .maxBodyBytes(maxBodyBytes)
                    .prefetch(prefetch)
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

        public String getTopicFilter() {
            return topicFilter;
        }

        public void setTopicFilter(String topicFilter) {
            this.topicFilter = topicFilter;
        }

        public int getQos() {
            return qos;
        }

        public void setQos(int qos) {
            this.qos = qos;
        }

        public boolean isCleanStart() {
            return cleanStart;
        }

        public void setCleanStart(boolean cleanStart) {
            this.cleanStart = cleanStart;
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

        public RetainedHandling getRetainedMessages() {
            return retainedMessages;
        }

        public void setRetainedMessages(RetainedHandling retainedMessages) {
            this.retainedMessages = retainedMessages;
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

        public long getMaxBodyBytes() {
            return maxBodyBytes;
        }

        public void setMaxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
        }

        public int getPrefetch() {
            return prefetch;
        }

        public void setPrefetch(int prefetch) {
            this.prefetch = prefetch;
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
