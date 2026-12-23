/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import com.azure.messaging.eventhubs.EventProcessorClientBuilder;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.EventHubNames;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One route from an event hub (and consumer group) into the engine: which events are consumed, what each does in the
 * engine and how its values are mapped. Immutable; validated when built, so an invalid route stops the application at
 * startup, never at the first event. Thread-safe.
 *
 * <p>The mappings read {@link MessageSource sources} of the event; see there for the syntax. Without {@code variables}
 * the body is stored as the process variable {@code payload}.
 */
public final class InboundSubscription {

    /** The engine's business key column holds 255 characters. */
    public static final int MAX_BUSINESS_KEY_LENGTH = 255;

    /** The default consumer group every event hub has. */
    public static final String DEFAULT_CONSUMER_GROUP = "$Default";

    /**
     * The largest {@code maxBodyBytes}: 1 MiB, the largest event Event Hubs accepts (on every tier but Basic, which
     * allows 256 KB); no event that the service delivers can be larger.
     */
    public static final long MAX_MAX_BODY_BYTES = 1024L * 1024;

    /** The default of {@code maxBodyBytes}: {@link #MAX_MAX_BODY_BYTES}; a larger event is refused as poison. */
    public static final long DEFAULT_MAX_BODY_BYTES = MAX_MAX_BODY_BYTES;

    /** The largest {@code prefetchCount}: the maximum of the Event Hubs client ({@code EventHubClientBuilder}). */
    public static final int MAX_PREFETCH_COUNT = 8000;

    /** The name of the process variable that carries the event id on a started instance (deduplication). */
    public static final String EVENT_ID_VARIABLE = "eventHubsEventId";

    public static final int DEFAULT_MAX_BATCH_SIZE = 10;
    public static final Duration DEFAULT_MAX_WAIT_TIME = Duration.ofSeconds(1);
    public static final Duration DEFAULT_RETRY_BACKOFF = Duration.ofSeconds(1);
    public static final Duration DEFAULT_MAX_RETRY_BACKOFF = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_ATTEMPTS = 5;

    /** The default of {@code checkpointTimeout}: how long storing the checkpoint of a round may take. */
    public static final Duration DEFAULT_CHECKPOINT_TIMEOUT = Duration.ofSeconds(30);

    /** The shortest {@code checkpointTimeout}: a Blob storage write takes longer than a few milliseconds. */
    public static final Duration MIN_CHECKPOINT_TIMEOUT = Duration.ofSeconds(1);

    /** The longest {@code checkpointTimeout}: a partition (and the stop) waits that long for a storage that hangs. */
    public static final Duration MAX_CHECKPOINT_TIMEOUT = Duration.ofMinutes(10);

    /**
     * The longest {@code maxWaitTime}. The SDK sets no maximum ({@code processEventBatch} only requires a positive
     * duration); an operational ceiling: a partition with few events waits this long before a round is handed over.
     */
    public static final Duration MAX_MAX_WAIT_TIME = Duration.ofMinutes(10);

    /**
     * The longest {@code retryBackoff} and {@code maxRetryBackoff}: an operational ceiling, so a failed event is tried
     * again at least once an hour, and the doubling of the backoff stays far from an overflow (at most twice this).
     */
    public static final Duration MAX_RETRY_BACKOFF = Duration.ofHours(1);

    /** The most {@code maxAttempts}: an operational ceiling; {@code BLOCK} retries without limit anyway. */
    public static final int MAX_MAX_ATTEMPTS = 1000;

    /**
     * The longest {@code loadBalancingInterval}. The SDK only requires a positive duration (default {@link
     * EventProcessorClientBuilder#DEFAULT_LOAD_BALANCING_UPDATE_INTERVAL}); an operational ceiling: ownership is
     * renewed at this interval, so a longer one leaves new instances idle and lost partitions unclaimed for longer.
     */
    public static final Duration MAX_LOAD_BALANCING_INTERVAL = Duration.ofMinutes(10);

    /**
     * The longest {@code ownershipExpiration}. The SDK only requires a positive duration (default {@link
     * EventProcessorClientBuilder#DEFAULT_OWNERSHIP_EXPIRATION_INTERVAL}); an operational ceiling: the partitions of an
     * instance that died stay unread this long.
     */
    public static final Duration MAX_OWNERSHIP_EXPIRATION = Duration.ofHours(1);

    private final String name;
    private final String connection;
    private final String eventHub;
    private final String consumerGroup;
    private final String checkpointContainer;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final MessageSource businessKey;
    private final Map<String, MessageSource> correlationKeys;
    private final Map<String, MessageSource> variables;
    private final BodyFormat bodyFormat;
    private final StartPosition startPosition;
    private final int maxBatchSize;
    private final Duration maxWaitTime;
    private final int prefetchCount;
    private final Duration retryBackoff;
    private final Duration maxRetryBackoff;
    private final int maxAttempts;
    private final FailureHandling onFailure;
    private final long maxBodyBytes;
    private final boolean deduplicate;
    private final Duration loadBalancingInterval;
    private final Duration ownershipExpiration;
    private final Duration checkpointTimeout;

    private InboundSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        this.eventHub = blankToNull(b.eventHub);
        if (eventHub == null) {
            throw invalid(name, "eventHub is required");
        }
        try {
            EventHubNames.check(eventHub);
        } catch (IllegalArgumentException e) {
            throw invalid(name, "eventHub: " + e.getMessage());
        }
        this.consumerGroup =
                b.consumerGroup == null || b.consumerGroup.isBlank() ? DEFAULT_CONSUMER_GROUP : b.consumerGroup;
        this.checkpointContainer = blankToNull(b.checkpointContainer);
        this.action = Objects.requireNonNull(b.action, "action");
        this.tenantId = blankToNull(b.tenantId);
        this.bodyFormat = Objects.requireNonNull(b.bodyFormat, "bodyFormat");
        if (action == InboundAction.START_PROCESS) {
            if (b.processDefinitionKey == null || b.processDefinitionKey.isBlank()) {
                throw invalid(name, "action START_PROCESS requires processDefinitionKey");
            }
            if (b.messageName != null && !b.messageName.isBlank()) {
                throw invalid(name, "action START_PROCESS does not take a messageName");
            }
            if (!b.correlationKeys.isEmpty()) {
                throw invalid(name, "action START_PROCESS does not take correlation keys");
            }
        } else {
            if (b.messageName == null || b.messageName.isBlank()) {
                throw invalid(name, "action " + action + " requires messageName");
            }
            if (b.processDefinitionKey != null && !b.processDefinitionKey.isBlank()) {
                throw invalid(name, "action " + action + " does not take a processDefinitionKey");
            }
            if (action == InboundAction.START_BY_MESSAGE && !b.correlationKeys.isEmpty()) {
                throw invalid(name, "action START_BY_MESSAGE does not take correlation keys");
            }
            if (action == InboundAction.CORRELATE_MESSAGE
                    && (b.businessKey == null || b.businessKey.isBlank())
                    && b.correlationKeys.isEmpty()) {
                // without a selector every waiting instance of the message name matches: with two of them every
                // delivery fails in the engine, with one the event reaches whichever instance happens to wait
                throw invalid(name, "action CORRELATE_MESSAGE requires a businessKey or at least one correlation key");
            }
        }
        this.processDefinitionKey = blankToNull(b.processDefinitionKey);
        this.messageName = blankToNull(b.messageName);
        this.businessKey =
                b.businessKey == null || b.businessKey.isBlank() ? null : source(b.businessKey, "businessKey");
        this.correlationKeys = parseAll(b.correlationKeys, "correlation key");
        Map<String, String> variableSources = b.variables.isEmpty() ? Map.of("payload", "body") : b.variables;
        this.variables = parseAll(variableSources, "variable");
        if (variables.containsKey(EVENT_ID_VARIABLE)) {
            throw invalid(name, "the variable name '" + EVENT_ID_VARIABLE + "' is reserved for the event id");
        }
        for (MessageSource source : allSources()) {
            if (bodyFormat == BodyFormat.TEXT && source.requiresJson()) {
                throw invalid(name, "source '%s' needs JSON, but bodyFormat is TEXT".formatted(source));
            }
        }
        this.startPosition = Objects.requireNonNull(b.startPosition, "startPosition");
        if (b.maxBatchSize < 1 || b.maxBatchSize > 1000) {
            throw invalid(name, "maxBatchSize must be between 1 and 1000");
        }
        this.maxBatchSize = b.maxBatchSize;
        requirePositiveAtMost(name, "maxWaitTime", b.maxWaitTime, MAX_MAX_WAIT_TIME);
        this.maxWaitTime = b.maxWaitTime;
        if (b.prefetchCount < 0 || b.prefetchCount > MAX_PREFETCH_COUNT) {
            throw invalid(
                    name,
                    "prefetchCount must be between 0 (the client's default of 500) and " + MAX_PREFETCH_COUNT + ", was "
                            + b.prefetchCount);
        }
        this.prefetchCount = b.prefetchCount;
        requirePositiveAtMost(name, "retryBackoff", b.retryBackoff, MAX_RETRY_BACKOFF);
        this.retryBackoff = b.retryBackoff;
        if (b.maxRetryBackoff == null
                || b.maxRetryBackoff.compareTo(b.retryBackoff) < 0
                || b.maxRetryBackoff.compareTo(MAX_RETRY_BACKOFF) > 0) {
            throw invalid(
                    name,
                    "maxRetryBackoff must be between retryBackoff (" + b.retryBackoff + ") and " + MAX_RETRY_BACKOFF
                            + ", was " + b.maxRetryBackoff);
        }
        this.maxRetryBackoff = b.maxRetryBackoff;
        if (b.maxAttempts < 1 || b.maxAttempts > MAX_MAX_ATTEMPTS) {
            throw invalid(name, "maxAttempts must be between 1 and " + MAX_MAX_ATTEMPTS + ", was " + b.maxAttempts);
        }
        this.maxAttempts = b.maxAttempts;
        this.onFailure = Objects.requireNonNull(b.onFailure, "onFailure");
        if (b.maxBodyBytes < 1 || b.maxBodyBytes > MAX_MAX_BODY_BYTES) {
            throw invalid(
                    name,
                    "maxBodyBytes must be between 1 and " + MAX_MAX_BODY_BYTES
                            + " (the largest event Event Hubs accepts)," + " was " + b.maxBodyBytes);
        }
        this.maxBodyBytes = b.maxBodyBytes;
        this.deduplicate = b.deduplicate;
        if (b.loadBalancingInterval != null) {
            requirePositiveAtMost(name, "loadBalancingInterval", b.loadBalancingInterval, MAX_LOAD_BALANCING_INTERVAL);
        }
        this.loadBalancingInterval = b.loadBalancingInterval;
        if (b.ownershipExpiration != null) {
            requirePositiveAtMost(name, "ownershipExpiration", b.ownershipExpiration, MAX_OWNERSHIP_EXPIRATION);
        }
        this.ownershipExpiration = b.ownershipExpiration;
        // the owner renews its ownership once per load-balancing interval; the renewal itself takes a Blob request, and
        // the round compares the blob's Last-Modified with this host's clock: an expiration of less than two
        // intervals leaves no room for one late renewal, so another instance could claim a partition its owner works on
        // (the SDK defaults are 30 s and 2 min, four times)
        Duration interval = loadBalancingInterval != null
                ? loadBalancingInterval
                : EventProcessorClientBuilder.DEFAULT_LOAD_BALANCING_UPDATE_INTERVAL;
        Duration expiration = ownershipExpiration != null
                ? ownershipExpiration
                : EventProcessorClientBuilder.DEFAULT_OWNERSHIP_EXPIRATION_INTERVAL;
        if (expiration.compareTo(interval.multipliedBy(2)) < 0) {
            throw invalid(
                    name,
                    "ownershipExpiration (" + expiration + ") must be at least twice loadBalancingInterval (" + interval
                            + "; an unset value is the SDK default), or an owner loses its partitions when one renewal"
                            + " is late");
        }
        if (b.checkpointTimeout == null
                || b.checkpointTimeout.compareTo(MIN_CHECKPOINT_TIMEOUT) < 0
                || b.checkpointTimeout.compareTo(MAX_CHECKPOINT_TIMEOUT) > 0) {
            throw invalid(
                    name,
                    "checkpointTimeout must be between " + MIN_CHECKPOINT_TIMEOUT + " and " + MAX_CHECKPOINT_TIMEOUT
                            + ", was " + b.checkpointTimeout);
        }
        this.checkpointTimeout = b.checkpointTimeout;
    }

    /**
     * Starts a subscription with this name: unique among the engine's subscriptions (checked when the consumers start),
     * used in logs and thread names.
     */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    private List<MessageSource> allSources() {
        List<MessageSource> all = new ArrayList<>(correlationKeys.values());
        all.addAll(variables.values());
        if (businessKey != null) {
            all.add(businessKey);
        }
        return all;
    }

    private Map<String, MessageSource> parseAll(Map<String, String> sources, String what) {
        Map<String, MessageSource> parsed = new LinkedHashMap<>();
        sources.forEach((key, expression) -> {
            requireText(key, what + " name");
            parsed.put(key, source(expression, what + " '" + key + "'"));
        });
        return Map.copyOf(parsed);
    }

    private MessageSource source(String expression, String what) {
        try {
            return MessageSource.parse(expression);
        } catch (IllegalArgumentException e) {
            throw invalid(name, what + ": " + e.getMessage());
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static String requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Event Hubs subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static void requirePositiveAtMost(String name, String setting, Duration value, Duration max) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(max) > 0) {
            throw invalid(name, setting + " must be positive and at most " + max + ", was " + value);
        }
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Event Hubs subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The connection name, {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    public String eventHub() {
        return eventHub;
    }

    public String consumerGroup() {
        return consumerGroup;
    }

    /** The checkpoint container of this route, {@code null} for the one of the connection. */
    public String checkpointContainer() {
        return checkpointContainer;
    }

    public InboundAction action() {
        return action;
    }

    public String processDefinitionKey() {
        return processDefinitionKey;
    }

    public String messageName() {
        return messageName;
    }

    public String tenantId() {
        return tenantId;
    }

    /** The business key source, {@code null} for none. */
    public MessageSource businessKey() {
        return businessKey;
    }

    public Map<String, MessageSource> correlationKeys() {
        return correlationKeys;
    }

    public Map<String, MessageSource> variables() {
        return variables;
    }

    public BodyFormat bodyFormat() {
        return bodyFormat;
    }

    public StartPosition startPosition() {
        return startPosition;
    }

    public int maxBatchSize() {
        return maxBatchSize;
    }

    public Duration maxWaitTime() {
        return maxWaitTime;
    }

    public int prefetchCount() {
        return prefetchCount;
    }

    public Duration retryBackoff() {
        return retryBackoff;
    }

    public Duration maxRetryBackoff() {
        return maxRetryBackoff;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public FailureHandling onFailure() {
        return onFailure;
    }

    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    public boolean deduplicate() {
        return deduplicate;
    }

    /** How often the consumers of the group rebalance the partitions, {@code null} for the client's default (30 s). */
    public Duration loadBalancingInterval() {
        return loadBalancingInterval;
    }

    /** How long a partition stays owned without an update, {@code null} for the client's default (2 min). */
    public Duration ownershipExpiration() {
        return ownershipExpiration;
    }

    /**
     * The longest the checkpoint of a round may take to store; a checkpoint that takes longer fails the round, which is
     * then delivered again.
     */
    public Duration checkpointTimeout() {
        return checkpointTimeout;
    }

    @Override
    public String toString() {
        return "InboundSubscription[" + name + ": event hub " + eventHub + ", consumer group " + consumerGroup + " -> "
                + action + (processDefinitionKey != null ? " " + processDefinitionKey : " " + messageName) + "]";
    }

    /** Builds an {@link InboundSubscription}. */
    public static final class Builder {
        private final String name;
        private String connection;
        private String eventHub;
        private String consumerGroup;
        private String checkpointContainer;
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private BodyFormat bodyFormat = BodyFormat.JSON;
        private StartPosition startPosition = StartPosition.LATEST;
        private int maxBatchSize = DEFAULT_MAX_BATCH_SIZE;
        private Duration maxWaitTime = DEFAULT_MAX_WAIT_TIME;
        private int prefetchCount;
        private Duration retryBackoff = DEFAULT_RETRY_BACKOFF;
        private Duration maxRetryBackoff = DEFAULT_MAX_RETRY_BACKOFF;
        private int maxAttempts = DEFAULT_MAX_ATTEMPTS;
        private FailureHandling onFailure = FailureHandling.BLOCK;
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
        private boolean deduplicate = true;
        private Duration loadBalancingInterval;
        private Duration ownershipExpiration;
        private Duration checkpointTimeout = DEFAULT_CHECKPOINT_TIMEOUT;

        private Builder(String name) {
            this.name = name;
        }

        /** The connection name; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** The event hub to consume. */
        public Builder eventHub(String eventHub) {
            this.eventHub = eventHub;
            return this;
        }

        /** The consumer group, default {@value InboundSubscription#DEFAULT_CONSUMER_GROUP}. */
        public Builder consumerGroup(String consumerGroup) {
            this.consumerGroup = consumerGroup;
            return this;
        }

        /** The blob container with the checkpoints; default: the one of the connection. */
        public Builder checkpointContainer(String checkpointContainer) {
            this.checkpointContainer = checkpointContainer;
            return this;
        }

        /** What an event does in the engine; with {@link #processDefinitionKey} or {@link #messageName}. */
        public Builder action(InboundAction action) {
            this.action = action;
            return this;
        }

        public Builder processDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        public Builder messageName(String messageName) {
            this.messageName = messageName;
            return this;
        }

        /** All correlation keys at once (variable name to source). */
        public Builder correlationKeys(Map<String, String> correlationKeys) {
            this.correlationKeys.putAll(correlationKeys);
            return this;
        }

        /** All mapped variables at once (variable name to source). */
        public Builder variables(Map<String, String> variables) {
            this.variables.putAll(variables);
            return this;
        }

        /** Start a process instance of the definition with this key. */
        public Builder startProcess(String processDefinitionKey) {
            this.action = InboundAction.START_PROCESS;
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate the message with a waiting instance. */
        public Builder correlateMessage(String messageName) {
            this.action = InboundAction.CORRELATE_MESSAGE;
            this.messageName = messageName;
            return this;
        }

        /** Start a process through its message start event. */
        public Builder startByMessage(String messageName) {
            this.action = InboundAction.START_BY_MESSAGE;
            this.messageName = messageName;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        /** The source of the business key, for example {@code $.orderId}. */
        public Builder businessKey(String source) {
            this.businessKey = source;
            return this;
        }

        /** A process variable the instance to correlate with must have, with the value of the source. */
        public Builder correlationKey(String variable, String source) {
            this.correlationKeys.put(variable, source);
            return this;
        }

        /** A process variable to set from a source. */
        public Builder variable(String variable, String source) {
            this.variables.put(variable, source);
            return this;
        }

        public Builder bodyFormat(BodyFormat bodyFormat) {
            this.bodyFormat = bodyFormat;
            return this;
        }

        public Builder startPosition(StartPosition startPosition) {
            this.startPosition = startPosition;
            return this;
        }

        /** The most events handed to one processing round (and checkpointed together), default 10. */
        public Builder maxBatchSize(int maxBatchSize) {
            this.maxBatchSize = maxBatchSize;
            return this;
        }

        /** How long a round waits for a full batch before it processes what it has, default 1 second. */
        public Builder maxWaitTime(Duration maxWaitTime) {
            this.maxWaitTime = maxWaitTime;
            return this;
        }

        /**
         * The client's prefetch count, 0 to {@value InboundSubscription#MAX_PREFETCH_COUNT}; 0 (the default) keeps the
         * client's default of 500. Events fetched ahead are held in the heap, up to 1 MiB each.
         */
        public Builder prefetchCount(int prefetchCount) {
            this.prefetchCount = prefetchCount;
            return this;
        }

        public Builder retryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
            return this;
        }

        public Builder maxRetryBackoff(Duration maxRetryBackoff) {
            this.maxRetryBackoff = maxRetryBackoff;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder onFailure(FailureHandling onFailure) {
            this.onFailure = onFailure;
            return this;
        }

        public Builder maxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
            return this;
        }

        /** Drop an event whose instance a start route already started (default true); see the README. */
        public Builder deduplicate(boolean deduplicate) {
            this.deduplicate = deduplicate;
            return this;
        }

        public Builder loadBalancingInterval(Duration loadBalancingInterval) {
            this.loadBalancingInterval = loadBalancingInterval;
            return this;
        }

        public Builder ownershipExpiration(Duration ownershipExpiration) {
            this.ownershipExpiration = ownershipExpiration;
            return this;
        }

        /**
         * The longest storing the checkpoint of a round may take, 1 second to 10 minutes, default 30 seconds.
         */
        public Builder checkpointTimeout(Duration checkpointTimeout) {
            this.checkpointTimeout = checkpointTimeout;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the route is not valid
         */
        public InboundSubscription build() {
            return new InboundSubscription(this);
        }
    }
}
