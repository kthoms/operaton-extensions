/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.spring;

import io.github.kthoms.operaton.connector.redis.RedisConnectorPlugin;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.consumer.InboundAction;
import io.github.kthoms.operaton.connector.redis.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.redis.consumer.StreamSubscription;
import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.redis.*}; mapped onto the plugin, no logic. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.redis")
public class RedisConnectorProperties {

    /**
     * The longest text an inbound entry or a delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value
     * (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = RedisConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named connections; the integration is only configured when at least one is set. */
    private Map<String, Connection> connections = new LinkedHashMap<>();

    /** The connection used when a task or subscription names none; optional when there is exactly one. */
    private String defaultConnection;

    private final Publisher publisher = new Publisher();
    private final Consumer consumer = new Consumer();

    /** Inbound subscriptions: stream entries that start processes or correlate messages. */
    private List<Subscription> subscriptions = new ArrayList<>();

    public Map<String, Connection> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, Connection> connections) {
        this.connections = connections;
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

    /** Settings of one Redis server. */
    public static class Connection {
        /** Host name; default localhost. Not combinable with uri. */
        private String host;
        /** Port; default 6379. */
        private Integer port;
        /** redis[s]://user:password@host:port/database. Not combinable with the other connection properties. */
        private String uri;
        /** Database number; default 0. */
        private Integer database;
        /** ACL user; needs a password. */
        private String username;
        /** Password; never logged. */
        private String password;
        /** TCP connect and handshake timeout. */
        private Duration connectTimeout = Duration.ofSeconds(10);
        /** How long a command waits for its reply; must exceed the poll timeout of every subscription on this connection. */
        private Duration commandTimeout = Duration.ofSeconds(10);

        private final Tls tls = new Tls();

        RedisConnectionConfig toConfig(String name) {
            return RedisConnectionConfig.builder(name)
                    .uri(uri)
                    .host(host)
                    .port(port)
                    .database(database)
                    .username(username)
                    .password(password)
                    .tls(tls.toTls())
                    .connectTimeout(connectTimeout)
                    .commandTimeout(commandTimeout)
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

        public Integer getDatabase() {
            return database;
        }

        public void setDatabase(Integer database) {
            this.database = database;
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

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getCommandTimeout() {
            return commandTimeout;
        }

        public void setCommandTimeout(Duration commandTimeout) {
            this.commandTimeout = commandTimeout;
        }

        public Tls getTls() {
            return tls;
        }
    }

    /** TLS settings of one connection. */
    public static class Tls {
        /** Connect over TLS. */
        private boolean enabled;
        /** Check that the server certificate matches the host name. */
        private boolean verifyHostname = true;
        /** PEM file with the CA certificate(s) that sign the server certificate; default: the JVM trust store. Not combinable with trust-store. */
        private String caCertificate;
        /** Trust store (alternative to ca-certificate). */
        private String trustStore;
        /** Password of the trust store; never logged. */
        private String trustStorePassword;
        /** Key store with the client certificate (mutual TLS). */
        private String keyStore;
        /** Password of the key store; never logged. */
        private String keyStorePassword;
        /** Store type of both stores. */
        private String storeType = "PKCS12";

        RedisConnectionConfig.Tls toTls() {
            return new RedisConnectionConfig.Tls(
                    enabled,
                    verifyHostname,
                    caCertificate,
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
        /** What to do when an after-commit PUBLISH or XADD fails: LOG or THROW. */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;
        /** The sender threads of after-commit commands. */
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
     * The bounded sender threads of after-commit commands: the engine thread that commits only hands a send over, so
     * a Redis that is down never holds an engine thread or database connection.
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
        /** How long stopping waits for the entry in progress. */
        private Duration shutdownTimeout = Duration.ofSeconds(15);

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One inbound subscription; see {@link StreamSubscription}. */
    public static class Subscription {
        /** Unique name, used for the thread names, the default group and the default dead-letter stream. */
        private String name;
        /** Connection to read from; default: the default connection. */
        private String connection;
        /** The stream to read. */
        private String stream;
        /** Consumer group; default operaton-<name>. */
        private String group;
        /** Create the group (and the stream) when the subscription starts. */
        private boolean createGroup = true;
        /** Where a newly created group starts: 0 (whole stream), $ (only new entries) or an entry id. */
        private String groupStartId = "0";
        /** START_PROCESS or CORRELATE_MESSAGE. */
        private InboundAction action;
        /** Process definition key (START_PROCESS). */
        private String processDefinitionKey;
        /** Message name (CORRELATE_MESSAGE). */
        private String messageName;
        /** Tenant of the process definition or the message. */
        private String tenantId;
        /** Source of the business key, for example $.orderId. */
        private String businessKey;
        /** Variable name to source: the target instance must have equal variables (CORRELATE_MESSAGE). */
        private Map<String, String> correlationKeys = new LinkedHashMap<>();
        /** Variable name to source of the variables to set; default payload: fields. */
        private Map<String, String> variables = new LinkedHashMap<>();
        /** Number of consumers (threads, connections). */
        private int concurrency = 1;
        /** Entries read per request. */
        private int batchSize = 10;
        /** How long one read blocks. */
        private Duration pollTimeout = Duration.ofSeconds(1);
        /** Pending entries idle this long are claimed from other consumers; must be positive. */
        private Duration claimIdle = Duration.ofSeconds(60);
        /** DEAD_LETTER or SKIP. */
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        /** Dead-letter stream; default <stream>.dlq. */
        private String deadLetterStream;
        /** Engine attempts before the entry is poison. */
        private int maxAttempts = 5;
        /** Pause after the first failed attempt. */
        private Duration initialBackoff = Duration.ofSeconds(1);
        /** Factor of the pause between attempts. */
        private double backoffMultiplier = 2.0;
        /** Longest pause between attempts. */
        private Duration maxBackoff = Duration.ofSeconds(30);

        StreamSubscription toSubscription() {
            return StreamSubscription.builder(name).connection(connection).stream(stream)
                    .group(group)
                    .createGroup(createGroup)
                    .groupStartId(groupStartId)
                    .action(action)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .concurrency(concurrency)
                    .batchSize(batchSize)
                    .pollTimeout(pollTimeout)
                    .claimIdle(claimIdle)
                    .onPoison(onPoison)
                    .deadLetterStream(deadLetterStream)
                    .maxAttempts(maxAttempts)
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

        public String getConnection() {
            return connection;
        }

        public void setConnection(String connection) {
            this.connection = connection;
        }

        public String getStream() {
            return stream;
        }

        public void setStream(String stream) {
            this.stream = stream;
        }

        public String getGroup() {
            return group;
        }

        public void setGroup(String group) {
            this.group = group;
        }

        public boolean isCreateGroup() {
            return createGroup;
        }

        public void setCreateGroup(boolean createGroup) {
            this.createGroup = createGroup;
        }

        public String getGroupStartId() {
            return groupStartId;
        }

        public void setGroupStartId(String groupStartId) {
            this.groupStartId = groupStartId;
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

        public Duration getPollTimeout() {
            return pollTimeout;
        }

        public void setPollTimeout(Duration pollTimeout) {
            this.pollTimeout = pollTimeout;
        }

        public Duration getClaimIdle() {
            return claimIdle;
        }

        public void setClaimIdle(Duration claimIdle) {
            this.claimIdle = claimIdle;
        }

        public PoisonHandling getOnPoison() {
            return onPoison;
        }

        public void setOnPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
        }

        public String getDeadLetterStream() {
            return deadLetterStream;
        }

        public void setDeadLetterStream(String deadLetterStream) {
            this.deadLetterStream = deadLetterStream;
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
