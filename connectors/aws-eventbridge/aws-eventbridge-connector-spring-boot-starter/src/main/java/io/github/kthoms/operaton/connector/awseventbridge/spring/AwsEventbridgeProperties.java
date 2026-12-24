/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.spring;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgePlugin;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.aws-eventbridge.*}; they only map onto the plugin's settings, which the
 * plugin validates when the engine is configured (CFG-2). The credentials are not part of {@link #toString()}.
 */
@ConfigurationProperties(prefix = AwsEventbridgeProperties.PREFIX)
public class AwsEventbridgeProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.aws-eventbridge";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Endpoint override for EventBridge and Scheduler (LocalStack, a VPC endpoint); unset for AWS. */
    private String endpoint;

    /** AWS region; with an endpoint override the default is us-east-1, else the AWS region chain. */
    private String region;

    /** Static access key id; set together with the secret key. Prefer the default credentials chain. */
    private String accessKey;

    /** Static secret access key; supply it from the environment or a secret store, never from a committed file. */
    private String secretKey;

    /** Session token for temporary credentials. */
    private String sessionToken;

    /** Named profile of the shared AWS credentials files. */
    private String profile;

    /** Allow plain http to an endpoint that is not a loopback address (logs a warning). */
    private boolean allowInsecureHttp = false;

    /** Time to open a connection. */
    private Duration connectTimeout = Duration.ofSeconds(5);

    /** Deadline of one HTTP attempt, the answer included. */
    private Duration requestTimeout = Duration.ofSeconds(10);

    /** Deadline of one API call with all SDK attempts; at least request-timeout. */
    private Duration apiCallTimeout = Duration.ofSeconds(30);

    /** Deadline of a whole connector call with the retries of failed entries; at least api-call-timeout. */
    private Duration maxCallDuration = Duration.ofSeconds(60);

    /** Size of the HTTP connection pool. */
    private int maxConnections = 50;

    /** Event bus name or ARN used when a call names none; unset: the account's default bus. */
    private String defaultEventBus;

    /** Most events of one call, 1 to 10. */
    private int maxEntries = 10;

    /** Most bytes the events of one call total, 1 to 262144. */
    private int maxRequestBytes = 262144;

    /** Most resource ARNs of one event, 0 to 100. */
    private int maxResources = 10;

    /** Deepest nesting of an event detail or a schedule input, 1 to 1000. */
    private int maxDetailDepth = 64;

    /** Most bytes of a schedule input, 1 to 262144. */
    private int maxScheduleInputBytes = 8192;

    /** Most bytes of one answer of AWS that are read, 1 to 16777216. */
    private int maxResponseBytes = 1048576;

    /** How often an entry that failed with a retryable error is sent, 1 to 10. */
    private int maxEntryAttempts = 3;

    /** Wait before the first retry of failed entries, doubled for each further one; at most 30 seconds. */
    private Duration entryRetryBackoff = Duration.ofMillis(200);

    /** Longest text a delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value (needs Spin JSON). */
    private int stringVariableLimit = 2000;

    /** Outbound delivery. */
    private final Delivery delivery = new Delivery();

    /**
     * ARN patterns a schedule's target ARN must match ({@code *} is the wildcard); empty: any ARN. A call that names
     * another target is refused, without echoing the value.
     */
    private List<String> allowedTargetArnPatterns = new ArrayList<>();

    /** The exact role ARNs a schedule may use; empty: any ARN. */
    private List<String> allowedRoleArns = new ArrayList<>();

    /** The exact event bus names or ARNs a call may name; empty: any valid bus (the default-event-bus is exempt). */
    private List<String> allowedEventBuses = new ArrayList<>();

    public List<String> getAllowedTargetArnPatterns() {
        return allowedTargetArnPatterns;
    }

    public void setAllowedTargetArnPatterns(List<String> allowedTargetArnPatterns) {
        this.allowedTargetArnPatterns = allowedTargetArnPatterns;
    }

    public List<String> getAllowedRoleArns() {
        return allowedRoleArns;
    }

    public void setAllowedRoleArns(List<String> allowedRoleArns) {
        this.allowedRoleArns = allowedRoleArns;
    }

    public List<String> getAllowedEventBuses() {
        return allowedEventBuses;
    }

    public void setAllowedEventBuses(List<String> allowedEventBuses) {
        this.allowedEventBuses = allowedEventBuses;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = sessionToken;
    }

    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = profile;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public Duration getApiCallTimeout() {
        return apiCallTimeout;
    }

    public void setApiCallTimeout(Duration apiCallTimeout) {
        this.apiCallTimeout = apiCallTimeout;
    }

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    public String getDefaultEventBus() {
        return defaultEventBus;
    }

    public void setDefaultEventBus(String defaultEventBus) {
        this.defaultEventBus = defaultEventBus;
    }

    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public int getMaxRequestBytes() {
        return maxRequestBytes;
    }

    public void setMaxRequestBytes(int maxRequestBytes) {
        this.maxRequestBytes = maxRequestBytes;
    }

    public int getMaxResources() {
        return maxResources;
    }

    public void setMaxResources(int maxResources) {
        this.maxResources = maxResources;
    }

    public int getMaxDetailDepth() {
        return maxDetailDepth;
    }

    public void setMaxDetailDepth(int maxDetailDepth) {
        this.maxDetailDepth = maxDetailDepth;
    }

    public int getMaxScheduleInputBytes() {
        return maxScheduleInputBytes;
    }

    public void setMaxScheduleInputBytes(int maxScheduleInputBytes) {
        this.maxScheduleInputBytes = maxScheduleInputBytes;
    }

    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    public int getMaxEntryAttempts() {
        return maxEntryAttempts;
    }

    public void setMaxEntryAttempts(int maxEntryAttempts) {
        this.maxEntryAttempts = maxEntryAttempts;
    }

    public Duration getEntryRetryBackoff() {
        return entryRetryBackoff;
    }

    public void setEntryRetryBackoff(Duration entryRetryBackoff) {
        this.entryRetryBackoff = entryRetryBackoff;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Delivery getDelivery() {
        return delivery;
    }

    /** Outbound delivery. */
    public static class Delivery {
        /** What happens when an after-commit delivery fails: LOG or THROW. */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;

        /** The sender threads of after-commit deliveries. */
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

    /** The bounded sender threads of after-commit deliveries. */
    public static class AfterCommit {
        /** Sender threads, 1 to 256. */
        private int threads = 1;

        /** After-commit deliveries that may wait for a thread, 1 to 1000000. */
        private int queueCapacity = 1000;

        /** How long closing waits for queued deliveries; positive, at most 5 minutes. */
        private Duration shutdownTimeout = Duration.ofSeconds(10);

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

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the plugin's.
     *
     * @return the plugin
     */
    public AwsEventbridgePlugin toPlugin() {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        if (endpoint != null) {
            plugin.setEndpoint(endpoint);
        }
        if (region != null) {
            plugin.setRegion(region);
        }
        if (accessKey != null) {
            plugin.setAccessKey(accessKey);
        }
        if (secretKey != null) {
            plugin.setSecretKey(secretKey);
        }
        if (sessionToken != null) {
            plugin.setSessionToken(sessionToken);
        }
        if (profile != null) {
            plugin.setProfile(profile);
        }
        plugin.setAllowInsecureHttp(allowInsecureHttp);
        plugin.setConnectTimeoutMillis(connectTimeout.toMillis());
        plugin.setRequestTimeoutMillis(requestTimeout.toMillis());
        plugin.setApiCallTimeoutMillis(apiCallTimeout.toMillis());
        plugin.setMaxCallDurationMillis(maxCallDuration.toMillis());
        plugin.setMaxConnections(maxConnections);
        if (defaultEventBus != null) {
            plugin.setDefaultEventBus(defaultEventBus);
        }
        plugin.setMaxEntries(maxEntries);
        plugin.setMaxRequestBytes(maxRequestBytes);
        plugin.setMaxResources(maxResources);
        plugin.setMaxDetailDepth(maxDetailDepth);
        plugin.setMaxScheduleInputBytes(maxScheduleInputBytes);
        plugin.setMaxResponseBytes(maxResponseBytes);
        plugin.setMaxEntryAttempts(maxEntryAttempts);
        plugin.setEntryRetryBackoffMillis(entryRetryBackoff.toMillis());
        plugin.setStringVariableLimit(stringVariableLimit);
        plugin.setDeliveryFailureMode(delivery.failureMode.name());
        plugin.setAfterCommitThreads(delivery.afterCommit.threads);
        plugin.setAfterCommitQueueCapacity(delivery.afterCommit.queueCapacity);
        plugin.setAfterCommitShutdownTimeoutMillis(delivery.afterCommit.shutdownTimeout.toMillis());
        plugin.setAllowedTargetArnPatterns(String.join(",", allowedTargetArnPatterns));
        plugin.setAllowedRoleArns(String.join(",", allowedRoleArns));
        plugin.setAllowedEventBuses(String.join(",", allowedEventBuses));
        // Spring resolves ${eventbridgePutEvents} and ${eventbridgeSchedule} from the context (declared by the
        // auto-configuration)
        plugin.setRegisterDelegateBeans(false);
        return plugin;
    }

    @Override
    public String toString() {
        return "AwsEventbridgeProperties[enabled=" + enabled + ", region=" + region + ", defaultEventBus="
                + defaultEventBus + "]";
    }
}
