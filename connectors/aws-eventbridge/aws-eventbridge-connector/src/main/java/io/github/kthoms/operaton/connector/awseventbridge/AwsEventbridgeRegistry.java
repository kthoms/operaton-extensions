/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventSender;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Sleeper;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.core.client.builder.SdkSyncClientBuilder;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.utils.SdkAutoCloseable;

/**
 * The AWS connection of one process engine and the {@link EventSender} that uses it: the validated settings, the
 * EventBridge and Scheduler clients on one shared HTTP client (created on first use) and the sender threads of
 * after-commit deliveries. Closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and never modified, the clients are created under a lock.
 */
public final class AwsEventbridgeRegistry implements AutoCloseable {

    private static final String DEFAULT_REGION = "us-east-1";

    private final AwsEventbridgeConfig config;
    private final AwsCredentialsProvider credentials;
    private final SdkHttpClient httpClient;
    private final EventSender sender;
    private EventBridgeClient eventBridge;
    private SchedulerClient scheduler;
    private volatile boolean closed;

    /**
     * @param config the settings; validated, and a copy is kept
     * @throws AwsEventbridgeException for an invalid configuration
     */
    public AwsEventbridgeRegistry(AwsEventbridgeConfig config) {
        this(config, null, null, Sleeper.system());
    }

    /**
     * @param config the settings; validated, and a copy is kept
     * @param failureHandler what happens when an after-commit delivery fails; {@code null}: the mode of the settings
     * @param dispatcher the sender threads, owned by the registry from now on; {@code null}: built from the settings
     * @param sleeper the wait between retries of failed entries
     * @throws AwsEventbridgeException for an invalid configuration
     */
    public AwsEventbridgeRegistry(
            AwsEventbridgeConfig config,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            Sleeper sleeper) {
        Objects.requireNonNull(config, "config");
        try {
            this.config = config.copy();
            this.config.validate();
        } catch (RuntimeException e) {
            if (dispatcher != null) {
                dispatcher.close();
            }
            throw e;
        }
        this.credentials = credentialsOf(this.config);
        this.httpClient = ApacheHttpClient.builder()
                .connectionTimeout(this.config.getConnectTimeout())
                .socketTimeout(this.config.getRequestTimeout())
                .maxConnections(this.config.getMaxConnections())
                .build();
        AfterCommitDispatcher threads = dispatcher != null
                ? dispatcher
                : new AfterCommitDispatcher(
                        this.config.getAfterCommitThreads(),
                        this.config.getAfterCommitQueueCapacity(),
                        this.config.getAfterCommitShutdownTimeout());
        this.sender = new EventSender(
                this.config,
                this::eventBridge,
                this::scheduler,
                failureHandler != null
                        ? failureHandler
                        : this.config.failureMode().handler(),
                threads,
                sleeper);
    }

    /** A copy of the validated settings. */
    public AwsEventbridgeConfig config() {
        return config.copy();
    }

    /** The longest text a delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /** The sender of events and schedules. */
    public EventSender sender() {
        return sender;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws AwsEventbridgeException when called outside a command or when {@link AwsEventbridgePlugin} is not
     *     registered with the engine
     */
    public static AwsEventbridgeRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AwsEventbridgeException(
                    "No EventBridge registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new AwsEventbridgeException(
                    "No EventBridge registry: the connector must run inside a process engine command");
        }
        AwsEventbridgePlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new AwsEventbridgeException("AwsEventbridgePlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AwsEventbridgePlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AwsEventbridgePlugin found) {
                return found;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AwsEventbridgePlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private synchronized EventBridgeClient eventBridge() {
        requireOpen();
        if (eventBridge == null) {
            eventBridge = build(EventBridgeClient.builder(), "EventBridge").build();
        }
        return eventBridge;
    }

    private synchronized SchedulerClient scheduler() {
        requireOpen();
        if (scheduler == null) {
            scheduler =
                    build(SchedulerClient.builder(), "EventBridge Scheduler").build();
        }
        return scheduler;
    }

    private void requireOpen() {
        if (closed) {
            throw new AwsEventbridgeException("The EventBridge registry is closed");
        }
    }

    private <B extends AwsClientBuilder<B, ?> & SdkSyncClientBuilder<B, ?>> B build(B builder, String what) {
        try {
            builder.credentialsProvider(credentials)
                    .overrideConfiguration(ClientOverrideConfiguration.builder()
                            .apiCallTimeout(config.getApiCallTimeout())
                            .apiCallAttemptTimeout(config.getRequestTimeout())
                            .addExecutionInterceptor(new BoundedResponses(config.getMaxResponseBytes()))
                            .build());
            if (config.getRegion() != null) {
                builder.region(Region.of(config.getRegion()));
            } else if (config.getEndpoint() != null) {
                builder.region(Region.of(DEFAULT_REGION));
            }
            if (config.getEndpoint() != null) {
                builder.endpointOverride(URI.create(config.getEndpoint()));
            }
            builder.httpClient(httpClient);
            return builder;
        } catch (SdkException e) {
            throw new AwsEventbridgeException(
                    "Cannot create the " + what + " client (is a region configured?): "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    /** Closes the sender threads (sending what is queued, bounded by the shutdown timeout), then the clients. */
    @Override
    public void close() {
        closed = true;
        try {
            sender.close();
        } finally {
            closeClients();
        }
    }

    private synchronized void closeClients() {
        if (eventBridge != null) {
            eventBridge.close();
            eventBridge = null;
        }
        if (scheduler != null) {
            scheduler.close();
            scheduler = null;
        }
        httpClient.close();
        if (config.getCredentialsProvider() == null && credentials instanceof SdkAutoCloseable closeable) {
            closeable.close();
        }
    }

    private static AwsCredentialsProvider credentialsOf(AwsEventbridgeConfig config) {
        if (config.getCredentialsProvider() != null) {
            return config.getCredentialsProvider();
        }
        if (config.getAccessKey() != null) {
            return StaticCredentialsProvider.create(
                    config.getSessionToken() != null
                            ? AwsSessionCredentials.create(
                                    config.getAccessKey(), config.getSecretKey(), config.getSessionToken())
                            : AwsBasicCredentials.create(config.getAccessKey(), config.getSecretKey()));
        }
        if (config.getProfile() != null) {
            return ProfileCredentialsProvider.create(config.getProfile());
        }
        return DefaultCredentialsProvider.builder().build();
    }
}
