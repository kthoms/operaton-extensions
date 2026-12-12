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
package io.github.kthoms.operaton.connector.nats.spring;

import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import io.github.kthoms.operaton.connector.nats.consumer.DeliverFrom;
import io.github.kthoms.operaton.connector.nats.consumer.InboundAction;
import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.nats.consumer.ValueFormat;
import io.github.kthoms.operaton.connector.nats.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.Options;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.nats.*}; mapped onto the plugin, no logic. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.nats")
public class NatsConnectorProperties {

    /** Named servers; optional with exactly one {@code io.nats.client.Options} bean (it becomes the server "default"). */
    private Map<String, Server> servers = new LinkedHashMap<>();

    /** The server used when a task or subscription names none; optional when there is exactly one server. */
    private String defaultServer;

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (the reply body of the request delegate,
     * a message body or JSON field an inbound subscription maps to a variable) becomes a JSON object value (needs Spin
     * JSON). 2000 is the width of the engine's text column on Oracle, 4000 on the other databases. Anything else
     * stops the start.
     */
    private int stringVariableLimit = NatsConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Publisher publisher = new Publisher();
    private final Consumer consumer = new Consumer();

    /** Inbound JetStream subscriptions: messages that start processes or correlate messages. */
    private List<Subscription> subscriptions = new ArrayList<>();

    public Map<String, Server> getServers() {
        return servers;
    }

    public void setServers(Map<String, Server> servers) {
        this.servers = servers;
    }

    public String getDefaultServer() {
        return defaultServer;
    }

    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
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

    /** One server: URLs and credentials, or the name of an {@code io.nats.client.Options} bean. */
    public static class Server {
        /** Server URLs ({@code nats://host:4222}); several for a cluster. Not with {@code optionsBean}. */
        private List<String> urls = new ArrayList<>();
        /** User for the connection. */
        private String username;
        /** Password; never logged. */
        private String password;
        /** Authentication token; never logged. */
        private String token;
        /** Path of a {@code .creds} file (JWT and NKey seed). */
        private String credentialsFile;
        /** PEM file with the CA certificate(s) that sign the server certificate (use tls:// URLs); not with trustStore. */
        private String caCertificate;
        /** Trust store file (alternative to caCertificate). */
        private String trustStore;
        /** Password of the trust store; never logged. */
        private String trustStorePassword;
        /** Key store file with the client certificate for mutual TLS. */
        private String keyStore;
        /** Password of the key store; never logged. */
        private String keyStorePassword;
        /** Type of the trust store and key store files. */
        private String storeType = "PKCS12";
        /** Time to wait for the connection handshake. */
        private Duration connectionTimeout = ServerConfig.DEFAULT_CONNECTION_TIMEOUT;
        /** Name of an {@code io.nats.client.Options} bean (TLS, authentication handler, ...) to use instead. */
        private String optionsBean;
        /** Pause between attempts of a consumer to reopen a lost connection. */
        private Duration recoveryInterval = ServerConfig.DEFAULT_RECOVERY_INTERVAL;
        /**
         * Accept opentls:// URLs, which trust every server certificate without verification. Default false: such a
         * URL is rejected. Only for a throw-away test server.
         */
        private boolean allowInsecureTls;

        ServerConfig toConfig(String name, Options options) {
            // every property goes to the builder, also with an Options bean: its check that the two cannot be
            // combined then fires, instead of the urls and credentials being dropped without a word
            ServerConfig.Builder builder = ServerConfig.builder(name)
                    .recoveryInterval(recoveryInterval)
                    .allowInsecureTls(allowInsecureTls)
                    .urls(urls)
                    .username(username)
                    .password(password)
                    .token(token)
                    .credentialsFile(credentialsFile)
                    .caCertificate(caCertificate)
                    .trustStore(trustStore, trustStorePassword)
                    .keyStore(keyStore, keyStorePassword)
                    .storeType(storeType)
                    .connectionTimeout(connectionTimeout);
            if (options != null) {
                builder.options(options);
            }
            return builder.build();
        }

        public List<String> getUrls() {
            return urls;
        }

        public void setUrls(List<String> urls) {
            this.urls = urls;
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

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public String getCredentialsFile() {
            return credentialsFile;
        }

        public void setCredentialsFile(String credentialsFile) {
            this.credentialsFile = credentialsFile;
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

        public Duration getConnectionTimeout() {
            return connectionTimeout;
        }

        public void setConnectionTimeout(Duration connectionTimeout) {
            this.connectionTimeout = connectionTimeout;
        }

        public String getOptionsBean() {
            return optionsBean;
        }

        public void setOptionsBean(String optionsBean) {
            this.optionsBean = optionsBean;
        }

        public boolean isAllowInsecureTls() {
            return allowInsecureTls;
        }

        public void setAllowInsecureTls(boolean allowInsecureTls) {
            this.allowInsecureTls = allowInsecureTls;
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
        /** How long stopping waits for the messages in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(15);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound subscription; see {@link NatsSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread names and the logs. */
        private String name;
        /** Server to consume from; default: the default server. */
        private String server;
        /** The JetStream stream that holds the messages; it must exist. */
        private String stream;
        /** Name of the durable consumer; created in the stream when it does not exist. */
        private String durable;
        /** Subject filter of the consumer, wildcards allowed (not with {@code bind}). */
        private String filterSubject;
        /** Use the existing durable consumer as it is. */
        private boolean bind;
        /** Where a new consumer starts: ALL, NEW or LAST. */
        private DeliverFrom deliverFrom = DeliverFrom.ALL;
        /** Time the server waits for an acknowledgement before it redelivers; extended while a message is processed. */
        private Duration ackWait = NatsSubscription.DEFAULT_ACK_WAIT;
        /** Delivery limit of the consumer, -1 for unlimited. */
        private long maxDeliver = -1;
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
        /** Number of workers pulling from the consumer. */
        private int concurrency = 1;
        /** DEAD_LETTER, TERMINATE or REJECT. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Subject poison messages are published to (DEAD_LETTER); a stream must store it. */
        private String deadLetterSubject;
        /** Attempts of the engine call before the message is poison. */
        private int maxAttempts = 5;
        /** Largest message body accepted; a larger message is poison. */
        private long maxBodyBytes = NatsSubscription.DEFAULT_MAX_BODY_BYTES;
        /** Pause before the second attempt. */
        private Duration initialBackoff = Duration.ofSeconds(1);
        /** Factor applied to the pause for every further attempt. */
        private double backoffMultiplier = 2.0;
        /** Upper bound of the pause. */
        private Duration maxBackoff = Duration.ofSeconds(30);

        NatsSubscription toSubscription() {
            return NatsSubscription.builder(name).server(server).stream(stream)
                    .durable(durable)
                    .filterSubject(filterSubject)
                    .bind(bind)
                    .deliverFrom(deliverFrom)
                    .ackWait(ackWait)
                    .maxDeliver(maxDeliver)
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
                    .deadLetterSubject(deadLetterSubject)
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

        public String getServer() {
            return server;
        }

        public void setServer(String server) {
            this.server = server;
        }

        public String getStream() {
            return stream;
        }

        public void setStream(String stream) {
            this.stream = stream;
        }

        public String getDurable() {
            return durable;
        }

        public void setDurable(String durable) {
            this.durable = durable;
        }

        public String getFilterSubject() {
            return filterSubject;
        }

        public void setFilterSubject(String filterSubject) {
            this.filterSubject = filterSubject;
        }

        public boolean isBind() {
            return bind;
        }

        public void setBind(boolean bind) {
            this.bind = bind;
        }

        public DeliverFrom getDeliverFrom() {
            return deliverFrom;
        }

        public void setDeliverFrom(DeliverFrom deliverFrom) {
            this.deliverFrom = deliverFrom;
        }

        public Duration getAckWait() {
            return ackWait;
        }

        public void setAckWait(Duration ackWait) {
            this.ackWait = ackWait;
        }

        public long getMaxDeliver() {
            return maxDeliver;
        }

        public void setMaxDeliver(long maxDeliver) {
            this.maxDeliver = maxDeliver;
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

        public String getDeadLetterSubject() {
            return deadLetterSubject;
        }

        public void setDeadLetterSubject(String deadLetterSubject) {
            this.deadLetterSubject = deadLetterSubject;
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
