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
package io.github.kthoms.operaton.connector.nats;

import io.github.kthoms.operaton.connector.nats.connector.NatsPublishDelegate;
import io.github.kthoms.operaton.connector.nats.connector.NatsRequestDelegate;
import io.github.kthoms.operaton.connector.nats.consumer.NatsProcessConsumer;
import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.nats.internal.LongText;
import io.github.kthoms.operaton.connector.nats.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the NATS integration of one engine: the named servers, the
 * {@code nats-publish} and {@code nats-request} connectors, the {@link NatsPublishDelegate} and {@link NatsRequestDelegate}
 * and the inbound JetStream subscriptions.
 *
 * <pre>{@code
 * NatsConnectorPlugin nats = new NatsConnectorPlugin();
 * nats.setServers(Map.of("main", ServerConfig.builder("main").url("nats://localhost:4222").build()));
 * nats.setSubscriptions(List.of(NatsSubscription.builder("payments")
 *     .stream("PAYMENTS").durable("operaton").filterSubject("payments.requested")
 *     .startProcess("payment-process").businessKey("$.paymentId").build()));
 * configuration.getProcessEnginePlugins().add(nats);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegates are registered as the expression beans {@value #PUBLISH_DELEGATE_BEAN} and
 * {@value #REQUEST_DELEGATE_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}
 * (use {@code operaton:delegateExpression="${natsPublish}"}); Spring applications get the same beans from the starter.
 * The Operaton Connect SPI keeps connectors in a JVM-wide registry, so the NATS connectors use the servers of the <em>last</em> plugin that was started in
 * the JVM; use one plugin per JVM.
 *
 * <p>Connections open on first use (publish) or when the consumers start. Properties are plain setters for XML
 * configuration. The plugin must be {@link #close() closed} after the engine (the Spring Boot starter does so; a
 * plain engine has no hook for it). Thread-safe after configuration.
 */
public class NatsConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the publish delegate bean for {@code operaton:delegateExpression}. */
    public static final String PUBLISH_DELEGATE_BEAN = "natsPublish";

    /** Name of the request/reply delegate bean for {@code operaton:delegateExpression}. */
    public static final String REQUEST_DELEGATE_BEAN = "natsRequest";

    /** Default {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(NatsConnectorPlugin.class);

    private Map<String, ServerConfig> serverConfigs = Map.of();
    private String defaultServer;
    private String urls;
    private String username;
    private String password;
    private String token;
    private String credentialsFile;
    private DeliveryFailureMode deliveryFailureMode = DeliveryFailureMode.LOG;
    private DeliveryFailureHandler deliveryFailureHandler;
    private List<NatsSubscription> subscriptions = List.of();
    private long shutdownTimeoutMillis = NatsProcessConsumer.DEFAULT_SHUTDOWN_TIMEOUT.toMillis();
    private boolean autoStartConsumers = true;
    private boolean registerDelegateBean = true;
    private int afterCommitThreads = AfterCommitDispatcher.DEFAULT_THREADS;
    private int afterCommitQueueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
    private Duration afterCommitShutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    // Locking: the servers and the delegates are read on every publish (job threads, inbound handler threads), so
    // reading them takes no lock once they exist. serversLock only serialises their creation and release.
    // lifecycleLock only guards the consumer list and its flags and is never held while a consumer starts or stops:
    // stopping waits for handler threads, and those threads publish through getServers().
    private volatile NatsServers servers;
    private volatile NatsPublishDelegate publishDelegate;
    private volatile NatsRequestDelegate requestDelegate;
    private final Object serversLock = new Object();
    private volatile boolean released;
    private final Object lifecycleLock = new Object();
    private final List<NatsProcessConsumer> consumers = new ArrayList<>();
    private boolean consumersStarted;
    private boolean starting;
    private long generation;
    private boolean closing;

    /** The servers by logical name; at least one is required. */
    public void setServers(Map<String, ServerConfig> servers) {
        this.serverConfigs = new LinkedHashMap<>(servers);
    }

    /**
     * Shorthand for one server named {@code default}, for configuration that can only set plain values (the engine's
     * XML or {@code bpm-platform.xml} plugin properties): comma-separated URLs. Ignored when {@link #setServers} is
     * used. Subscriptions and TLS need Java configuration.
     */
    public void setUrls(String urls) {
        this.urls = urls;
    }

    /** User of the shorthand server, see {@link #setUrls(String)}. */
    public void setUsername(String username) {
        this.username = username;
    }

    /** Password of the shorthand server; never logged. */
    public void setPassword(String password) {
        this.password = password;
    }

    /** Token of the shorthand server; never logged. */
    public void setToken(String token) {
        this.token = token;
    }

    /** Path of a {@code .creds} file for the shorthand server. */
    public void setCredentialsFile(String credentialsFile) {
        this.credentialsFile = credentialsFile;
    }

    /** The server used when a task or subscription names none; optional when exactly one server is configured. */
    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
    }

    /** What happens when an after-commit publish fails: {@code LOG} (default) or {@code THROW}. */
    public void setDeliveryFailureMode(DeliveryFailureMode deliveryFailureMode) {
        this.deliveryFailureMode = deliveryFailureMode;
    }

    /** Same as {@link #setDeliveryFailureMode}, as text ({@code LOG} or {@code THROW}) for plain-value configuration. */
    public void setDeliveryFailureModeName(String mode) {
        this.deliveryFailureMode = DeliveryFailureMode.valueOf(mode.trim().toUpperCase(java.util.Locale.ROOT));
    }

    /** A custom handler for failed after-commit publishes; takes precedence over the mode. */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    /**
     * Threads that send {@code AFTER_COMMIT} messages (1-256, default 1, which keeps the commit order); the committing
     * engine thread only hands over.
     */
    public void setAfterCommitThreads(int afterCommitThreads) {
        this.afterCommitThreads = afterCommitThreads;
    }

    /** How many {@code AFTER_COMMIT} messages may wait for a sender thread (1-1,000,000, default 1000). */
    public void setAfterCommitQueueCapacity(int afterCommitQueueCapacity) {
        this.afterCommitQueueCapacity = afterCommitQueueCapacity;
    }

    /**
     * How long {@link #close()} waits for queued and running {@code AFTER_COMMIT} sends, milliseconds (default 10000,
     * at most 5 minutes); messages still unsent after that are reported to the failure handler.
     */
    public void setAfterCommitShutdownTimeoutMillis(long afterCommitShutdownTimeoutMillis) {
        this.afterCommitShutdownTimeout = Duration.ofMillis(afterCommitShutdownTimeoutMillis);
    }

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text (a reply body of the request delegate, a
     * message body or JSON field an inbound subscription maps to a variable) is stored as a JSON object value that
     * reads back as the same {@code String}, which needs Spin JSON in the engine. Default 2000, the width of the
     * engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. Set it before
     * the delegates are used.
     *
     * @throws IllegalArgumentException for a value outside 1 to 4000, so the engine does not start
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setSubscriptions(List<NatsSubscription> subscriptions) {
        this.subscriptions = List.copyOf(subscriptions);
    }

    /** How long stopping the consumers waits for the messages in progress, milliseconds; default 15000. */
    public void setShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        if (shutdownTimeoutMillis <= 0) {
            throw new IllegalArgumentException("NATS: shutdownTimeoutMillis must be positive");
        }
        this.shutdownTimeoutMillis = shutdownTimeoutMillis;
    }

    /**
     * Whether the consumers start when the engine has been built (default). Set to {@code false} to start them
     * yourself with {@link #startConsumers(ProcessEngine)}, for example after the deployments.
     */
    public void setAutoStartConsumers(boolean autoStartConsumers) {
        this.autoStartConsumers = autoStartConsumers;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #PUBLISH_DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBean(boolean registerDelegateBean) {
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The named servers; created on first use. No connection is opened yet. Lock-free once created.
     *
     * @throws IllegalArgumentException when no server is configured or the default server is invalid
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public NatsServers getServers() {
        if (released) {
            throw new IllegalStateException("The NATS plugin is closed");
        }
        NatsServers current = servers;
        if (current != null) {
            return current;
        }
        synchronized (serversLock) {
            return serversLocked();
        }
    }

    private NatsServers serversLocked() {
        if (released) {
            throw new IllegalStateException("The NATS plugin is closed");
        }
        if (servers == null) {
            DeliveryFailureHandler handler =
                    deliveryFailureHandler != null ? deliveryFailureHandler : deliveryFailureMode.handler();
            Map<String, ServerConfig> configs = serverConfigs;
            if (configs.isEmpty() && urls != null && !urls.isBlank()) {
                configs = Map.of(
                        "default",
                        ServerConfig.builder("default")
                                .urls(java.util.Arrays.stream(urls.split(","))
                                        .map(String::trim)
                                        .toList())
                                .username(username)
                                .password(password)
                                .token(token)
                                .credentialsFile(credentialsFile)
                                .build());
            }
            servers = new NatsServers(
                    configs,
                    defaultServer,
                    handler,
                    new AfterCommitDispatcher(
                            afterCommitThreads, afterCommitQueueCapacity, afterCommitShutdownTimeout));
        }
        return servers;
    }

    /** The publish delegate for {@code operaton:delegateExpression}; see {@link NatsPublishDelegate}. */
    public NatsPublishDelegate getPublishDelegate() {
        NatsPublishDelegate current = publishDelegate;
        if (current != null && !released) {
            return current;
        }
        synchronized (serversLock) {
            if (publishDelegate == null) {
                publishDelegate = new NatsPublishDelegate(serversLocked(), stringVariableLimit);
            }
            return publishDelegate;
        }
    }

    /** The request/reply delegate for {@code operaton:delegateExpression}; see {@link NatsRequestDelegate}. */
    public NatsRequestDelegate getRequestDelegate() {
        NatsRequestDelegate current = requestDelegate;
        if (current != null && !released) {
            return current;
        }
        synchronized (serversLock) {
            if (requestDelegate == null) {
                requestDelegate = new NatsRequestDelegate(serversLocked(), stringVariableLimit);
            }
            return requestDelegate;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getServers();
        for (NatsSubscription subscription : subscriptions) {
            getServers().get(subscription.server()); // fails now for an unknown server
        }
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}' ({}) and '{}' ({}) there",
                        PUBLISH_DELEGATE_BEAN,
                        NatsPublishDelegate.class.getSimpleName(),
                        REQUEST_DELEGATE_BEAN,
                        NatsRequestDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(PUBLISH_DELEGATE_BEAN, getPublishDelegate());
                beans.put(REQUEST_DELEGATE_BEAN, getRequestDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getServers());
        } else {
            LOG.info(
                    "Operaton Connect is not on the class path: the {} connector is not available",
                    "nats-publish, nats-request");
        }
        if (autoStartConsumers) {
            startConsumers(processEngine);
        }
    }

    /**
     * Starts one {@link NatsProcessConsumer} per subscription. Blocks while the consumers connect, but never blocks
     * publishes or {@link #getServers()}.
     *
     * @throws IllegalStateException when already started, the plugin is closed, or a consumer cannot be created
     * @throws io.github.kthoms.operaton.connector.nats.server.NatsConnectionException when a server is unreachable
     */
    public void startConsumers(ProcessEngine processEngine) {
        long myGeneration;
        synchronized (lifecycleLock) {
            if (closing) {
                throw new IllegalStateException("The NATS plugin is closed");
            }
            if (starting) {
                throw new IllegalStateException("The NATS consumers are already starting");
            }
            if (consumersStarted) {
                throw new IllegalStateException("The NATS consumers are already started");
            }
            consumersStarted = true;
            starting = true;
            myGeneration = generation;
        }
        try {
            if (!(processEngine.getProcessEngineConfiguration()
                    instanceof ProcessEngineConfigurationImpl configuration)) {
                throw new IllegalStateException("The NATS consumers need a ProcessEngineConfigurationImpl to store long"
                        + " texts, the engine has a "
                        + processEngine
                                .getProcessEngineConfiguration()
                                .getClass()
                                .getName());
            }
            warnWithoutJsonSerializer(configuration);
            NatsServers natsServers = getServers();
            for (NatsSubscription subscription : subscriptions) {
                NatsProcessConsumer consumer = NatsProcessConsumer.create(
                        subscription,
                        natsServers.get(subscription.server()),
                        processEngine.getRuntimeService(),
                        Duration.ofMillis(shutdownTimeoutMillis),
                        stringVariableLimit,
                        configuration);
                synchronized (lifecycleLock) {
                    if (closing || generation != myGeneration) {
                        throw new IllegalStateException(
                                "The NATS consumers were stopped while they started; the remaining ones are not started");
                    }
                    consumers.add(consumer);
                }
                consumer.start();
            }
            synchronized (lifecycleLock) {
                if (closing || generation != myGeneration) {
                    throw new IllegalStateException("The NATS consumers were stopped while they started");
                }
            }
        } catch (RuntimeException e) {
            stopConsumers();
            throw e;
        } finally {
            synchronized (lifecycleLock) {
                starting = false;
            }
        }
    }

    /**
     * Logs once, when the consumers start, that texts over the {@code string-variable-limit} cannot be stored by an
     * engine without a JSON serializer (Spin JSON), so the operator knows before the first long message arrives.
     */
    private void warnWithoutJsonSerializer(ProcessEngineConfigurationImpl configuration) {
        if (!subscriptions.isEmpty() && !LongText.hasJsonSerializer(configuration)) {
            LOG.warn(
                    "The NATS plugin has {} subscription(s) but the engine has no JSON serializer (Spin JSON):"
                            + " a message whose mapped text is longer than the string-variable-limit ({}) cannot be stored"
                            + " and is poison, dead-lettered (on-poison dead-letter), redelivered (reject) or lost (terminate). Add operaton-engine-plugin-spin and"
                            + " operaton-spin-dataformat-json-jackson, or, on a database other than Oracle, set"
                            + " string-variable-limit to 4000",
                    subscriptions.size(),
                    stringVariableLimit);
        }
    }

    /** Stops the consumers gracefully; waits for the messages in progress, holding no plugin lock. */
    public void stopConsumers() {
        List<NatsProcessConsumer> stopping;
        synchronized (lifecycleLock) {
            stopping = List.copyOf(consumers);
            consumers.clear();
            consumersStarted = false;
            generation++;
        }
        stopping.forEach(NatsProcessConsumer::close);
    }

    /** The running consumers, for status and tests. */
    public List<NatsProcessConsumer> getConsumers() {
        synchronized (lifecycleLock) {
            return List.copyOf(consumers);
        }
    }

    /**
     * Stops the consumers, then drains the after-commit sender threads (bounded by the after-commit shutdown timeout)
     * and closes the connections. Publishes after this fail loudly.
     */
    @Override
    public void close() {
        synchronized (lifecycleLock) {
            closing = true;
        }
        // in-flight handlers still need the servers while the consumers stop, so they are released afterwards
        stopConsumers();
        NatsServers toClose;
        synchronized (serversLock) {
            released = true;
            toClose = servers;
            servers = null;
            publishDelegate = null;
            requestDelegate = null;
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
