/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import io.github.kthoms.operaton.connector.awseventbridge.delegate.PutEventsDelegate;
import io.github.kthoms.operaton.connector.awseventbridge.delegate.ScheduleDelegate;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;

/**
 * Process engine plugin that configures the Amazon EventBridge integration of one engine: the connection to AWS, the
 * limits of a call and the after-commit sender for the {@code eventbridge-put-events} and {@code eventbridge-schedule}
 * connectors and delegates.
 *
 * <pre>{@code
 * AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
 * plugin.setRegion("eu-central-1");
 * plugin.setDefaultEventBus("orders");
 * configuration.getProcessEnginePlugins().add(plugin);   // with the ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The connectors are registered through the Connect SPI; they find the settings of the engine that runs the task
 * through this plugin. The delegates are registered as the expression beans {@value #PUT_EVENTS_BEAN} and {@value
 * #SCHEDULE_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()}; Spring
 * applications get them from the starter.
 *
 * <p>Every setting is a text, {@code int}, {@code long} or {@code boolean} property, so {@code bpm-platform.xml} can set
 * it; a credentials provider or a failure handler (objects) is set in a subclass. The settings are checked when the
 * engine is configured ({@code preInit}): an invalid value stops the engine. The plugin must be {@link #close()
 * closed} after the engine (the Spring Boot starter does so; a plain engine has no hook for it). Thread-safe after
 * configuration.
 */
public class AwsEventbridgePlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the put-events delegate bean for {@code operaton:delegateExpression}. */
    public static final String PUT_EVENTS_BEAN = "eventbridgePutEvents";

    /** Name of the schedule delegate bean for {@code operaton:delegateExpression}. */
    public static final String SCHEDULE_BEAN = "eventbridgeSchedule";

    private static final Logger LOG = LoggerFactory.getLogger(AwsEventbridgePlugin.class);

    private final AwsEventbridgeConfig config = new AwsEventbridgeConfig();
    private DeliveryFailureHandler deliveryFailureHandler;
    private boolean registerDelegateBeans = true;

    // registryLock only serialises the creation and the release of the registry; reading it takes no lock once it
    // exists
    private volatile AwsEventbridgeRegistry registry;
    private final Object registryLock = new Object();
    private volatile boolean released;

    /** A copy of the settings in force. */
    public AwsEventbridgeConfig getConfig() {
        return config.copy();
    }

    /**
     * A credentials provider of the application (a secret store, an STS call); excludes the access key and the profile.
     * Not expressible in {@code bpm-platform.xml}: a shared engine sets it in a plugin subclass.
     */
    public void setCredentialsProvider(AwsCredentialsProvider credentialsProvider) {
        requireNotStarted();
        config.setCredentialsProvider(credentialsProvider);
    }

    /**
     * A custom handler for failed after-commit deliveries; takes precedence over the failure mode. {@code onFailure}
     * runs on a sender thread and must not block for long; {@code onRejected} runs on the committing thread.
     */
    public void setDeliveryFailureHandler(DeliveryFailureHandler deliveryFailureHandler) {
        requireNotStarted();
        this.deliveryFailureHandler = deliveryFailureHandler;
    }

    /**
     * Whether {@code preInit} exposes the delegates as the expression beans {@value #PUT_EVENTS_BEAN} and {@value
     * #SCHEDULE_BEAN} through {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where
     * expressions resolve beans from a container (Spring): setting a beans map there would hide the container's beans.
     */
    public void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /** Sets the endpoint override for EventBridge and Scheduler (LocalStack, a VPC endpoint); unset for AWS. */
    public void setEndpoint(String value) {
        requireNotStarted();
        config.setEndpoint(value);
    }

    /** Sets the AWS region; with an endpoint override the default is us-east-1, else the AWS region chain. */
    public void setRegion(String value) {
        requireNotStarted();
        config.setRegion(value);
    }

    /** Sets the static access key id; set together with the secret key. */
    public void setAccessKey(String value) {
        requireNotStarted();
        config.setAccessKey(value);
    }

    /** Sets the static secret access key; never put it in {@code bpm-platform.xml} or the repository. */
    public void setSecretKey(String value) {
        requireNotStarted();
        config.setSecretKey(value);
    }

    /** Sets the session token for temporary credentials. */
    public void setSessionToken(String value) {
        requireNotStarted();
        config.setSessionToken(value);
    }

    /** Sets the named profile of the shared AWS credentials files. */
    public void setProfile(String value) {
        requireNotStarted();
        config.setProfile(value);
    }

    /** Sets the allow plain http to an endpoint that is not a loopback address (logs a warning). */
    public void setAllowInsecureHttp(boolean value) {
        requireNotStarted();
        config.setAllowInsecureHttp(value);
    }

    /** Sets the time to open a connection, milliseconds; default 5000. */
    public void setConnectTimeoutMillis(long value) {
        requireNotStarted();
        config.setConnectTimeout(Duration.ofMillis(value));
    }

    /** Sets the deadline of one HTTP attempt, the answer included, milliseconds; default 10000. */
    public void setRequestTimeoutMillis(long value) {
        requireNotStarted();
        config.setRequestTimeout(Duration.ofMillis(value));
    }

    /** Sets the deadline of one API call with all SDK attempts, milliseconds, at least the request timeout; default 30000. */
    public void setApiCallTimeoutMillis(long value) {
        requireNotStarted();
        config.setApiCallTimeout(Duration.ofMillis(value));
    }

    /** Sets the deadline of a whole connector call with the retries of failed entries, milliseconds, at least the API call timeout; default 60000. */
    public void setMaxCallDurationMillis(long value) {
        requireNotStarted();
        config.setMaxCallDuration(Duration.ofMillis(value));
    }

    /** Sets the size of the HTTP connection pool; default 50. */
    public void setMaxConnections(int value) {
        requireNotStarted();
        config.setMaxConnections(value);
    }

    /** Sets the event bus name or ARN used when a call names none; unset: the account's default bus. */
    public void setDefaultEventBus(String value) {
        requireNotStarted();
        config.setDefaultEventBus(value);
    }

    /** Sets the most events of one call, 1 to 10; default 10. */
    public void setMaxEntries(int value) {
        requireNotStarted();
        config.setMaxEntries(value);
    }

    /** Sets the most bytes the events of one call total, 1 to 262144; default 262144. */
    public void setMaxRequestBytes(int value) {
        requireNotStarted();
        config.setMaxRequestBytes(value);
    }

    /** Sets the most resource ARNs of one event, 0 to 100; default 10. */
    public void setMaxResources(int value) {
        requireNotStarted();
        config.setMaxResources(value);
    }

    /** Sets the deepest nesting of an event detail or a schedule input, 1 to 1000; default 64. */
    public void setMaxDetailDepth(int value) {
        requireNotStarted();
        config.setMaxDetailDepth(value);
    }

    /** Sets the most bytes of a schedule input, 1 to 262144; default 8192. */
    public void setMaxScheduleInputBytes(int value) {
        requireNotStarted();
        config.setMaxScheduleInputBytes(value);
    }

    /** Sets the how often an entry that failed with a retryable error is sent, 1 to 10; default 3. */
    public void setMaxEntryAttempts(int value) {
        requireNotStarted();
        config.setMaxEntryAttempts(value);
    }

    /** Sets the wait before the first retry of failed entries, doubled for each further one, at most 30000; default 200. */
    public void setEntryRetryBackoffMillis(long value) {
        requireNotStarted();
        config.setEntryRetryBackoff(Duration.ofMillis(value));
    }

    /** Sets the longest text a delegate stores as a string variable, 1 to 4000; default 2000. */
    public void setStringVariableLimit(int value) {
        requireNotStarted();
        config.setStringVariableLimit(value);
    }

    /** Sets the what happens when an after-commit delivery fails: LOG (default) or THROW. */
    public void setDeliveryFailureMode(String value) {
        requireNotStarted();
        config.setDeliveryFailureMode(value);
    }

    /** Sets the sender threads of after-commit deliveries, 1 to 256; default 1. */
    public void setAfterCommitThreads(int value) {
        requireNotStarted();
        config.setAfterCommitThreads(value);
    }

    /** Sets the after-commit deliveries that may wait for a thread, 1 to 1000000; default 1000. */
    public void setAfterCommitQueueCapacity(int value) {
        requireNotStarted();
        config.setAfterCommitQueueCapacity(value);
    }

    /** Sets the how long closing waits for queued deliveries, milliseconds, at most 300000; default 10000. */
    public void setAfterCommitShutdownTimeoutMillis(long value) {
        requireNotStarted();
        config.setAfterCommitShutdownTimeout(Duration.ofMillis(value));
    }

    /**
     * Sets the ARN patterns a schedule's target ARN must match, comma separated ({@code *} is the wildcard); unset: any
     * ARN. A part that is no ARN pattern stops the start, so does a comma inside an ARN.
     */
    public void setAllowedTargetArnPatterns(String commaSeparated) {
        requireNotStarted();
        config.setAllowedTargetArnPatterns(split(commaSeparated));
    }

    /** Sets the exact role ARNs a schedule may use, comma separated; unset: any ARN. */
    public void setAllowedRoleArns(String commaSeparated) {
        requireNotStarted();
        config.setAllowedRoleArns(split(commaSeparated));
    }

    /** Sets the exact event bus names or ARNs a call may name, comma separated; unset: any valid bus. */
    public void setAllowedEventBuses(String commaSeparated) {
        requireNotStarted();
        config.setAllowedEventBuses(split(commaSeparated));
    }

    private static java.util.List<String> split(String commaSeparated) {
        return commaSeparated == null || commaSeparated.isBlank()
                ? java.util.List.of()
                : java.util.List.of(commaSeparated.split(",", -1));
    }

    /** Sets the most bytes of one answer of AWS that are read, 1 to 16777216; default 1048576. */
    public void setMaxResponseBytes(int value) {
        requireNotStarted();
        config.setMaxResponseBytes(value);
    }

    private void requireNotStarted() {
        if (registry != null) {
            throw new AwsEventbridgeException(
                    "The EventBridge plugin is configured already (the engine started): set its properties before that");
        }
    }

    /**
     * The registry with the connection; created on first use. Lock-free once created.
     *
     * @throws AwsEventbridgeException when the configuration is invalid or the plugin is {@link #close() closed}
     */
    public AwsEventbridgeRegistry getRegistry() {
        if (released) {
            throw new AwsEventbridgeException("The EventBridge plugin is closed");
        }
        AwsEventbridgeRegistry current = registry;
        if (current != null) {
            return current;
        }
        synchronized (registryLock) {
            if (released) {
                throw new AwsEventbridgeException("The EventBridge plugin is closed");
            }
            if (registry == null) {
                registry = new AwsEventbridgeRegistry(
                        config,
                        deliveryFailureHandler,
                        null,
                        io.github.kthoms.operaton.connector.awseventbridge.outbound.Sleeper.system());
            }
            return registry;
        }
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getRegistry();
        if (!registerDelegateBeans) {
            return;
        }
        Map<Object, Object> existing = configuration.getBeans();
        if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
            LOG.warn(
                    "The engine resolves expression beans from a Spring context: declare the beans '{}' ({}) and '{}'"
                            + " ({}) there",
                    PUT_EVENTS_BEAN,
                    PutEventsDelegate.class.getSimpleName(),
                    SCHEDULE_BEAN,
                    ScheduleDelegate.class.getSimpleName());
            return;
        }
        Map<Object, Object> beans = new HashMap<>();
        if (existing != null) {
            beans.putAll(existing);
        }
        beans.put(PUT_EVENTS_BEAN, new PutEventsDelegate(getRegistry()));
        beans.put(SCHEDULE_BEAN, new ScheduleDelegate(getRegistry()));
        configuration.setBeans(beans);
    }

    /**
     * Closes the registry: sends the queued after-commit deliveries first (bounded by the shutdown timeout), then
     * closes the AWS clients. A closed plugin refuses new sends. Idempotent.
     */
    @Override
    public void close() {
        AwsEventbridgeRegistry toClose;
        synchronized (registryLock) {
            released = true;
            toClose = registry;
            registry = null;
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
