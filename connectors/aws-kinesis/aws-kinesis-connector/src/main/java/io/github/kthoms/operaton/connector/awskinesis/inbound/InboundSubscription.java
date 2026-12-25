/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import io.github.kthoms.operaton.connector.awskinesis.internal.StreamNames;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One route from a Kinesis stream into the engine: which records are consumed, what each does in the engine and how its
 * values are mapped. Immutable; validated when built, so an invalid route stops the application at startup, never at the
 * first record. Thread-safe.
 *
 * <p>The mappings read {@link MessageSource sources} of the record; see there for the syntax. Without {@code variables}
 * the body is stored as the process variable {@code payload}.
 *
 * <p>The checkpoints and shard leases of a subscription are keyed by its {@link #name() name} and its stream: renaming a
 * subscription starts it as a new consumer (from its {@link StartPosition}), and two engine nodes with a subscription of
 * the same name on the same stream and checkpoint table share the shards between them.
 */
public final class InboundSubscription {

    /** The engine's business key column holds 255 characters. */
    public static final int MAX_BUSINESS_KEY_LENGTH = 255;

    /** The name of the process variable that carries the record id on a started instance (deduplication). */
    public static final String EVENT_ID_VARIABLE = "kinesisEventId";

    /** The most records one {@code GetRecords} call returns (https://docs.aws.amazon.com/kinesis/latest/APIReference/API_GetRecords.html). */
    public static final int MAX_MAX_RECORDS = 10_000;

    /** The default of {@code maxRecords}. */
    public static final int DEFAULT_MAX_RECORDS = 100;

    /** The largest {@code maxBodyBytes}: 10 MiB, the largest record Kinesis supports. */
    public static final long MAX_MAX_BODY_BYTES = 10L * 1024 * 1024;

    /** The default of {@code maxBodyBytes}: 1 MiB, the default maximum record size of a stream; a larger record is poison. */
    public static final long DEFAULT_MAX_BODY_BYTES = 1024L * 1024;

    /** The deepest nesting {@code maxJsonDepth} accepts: the default limit of Jackson. */
    public static final int MAX_MAX_JSON_DEPTH = 1000;

    /** The default of {@code maxJsonDepth}. */
    public static final int DEFAULT_MAX_JSON_DEPTH = 64;

    /** The shortest {@code pollInterval}: a shard supports 5 {@code GetRecords} calls per second. */
    public static final Duration MIN_POLL_INTERVAL = Duration.ofMillis(200);

    /** The longest {@code pollInterval}: an operational ceiling, records wait this long before they are read. */
    public static final Duration MAX_POLL_INTERVAL = Duration.ofMinutes(1);

    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(1);
    public static final Duration DEFAULT_RETRY_BACKOFF = Duration.ofSeconds(1);
    public static final Duration DEFAULT_MAX_RETRY_BACKOFF = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_ATTEMPTS = 5;

    /**
     * The longest {@code retryBackoff} and {@code maxRetryBackoff}: an operational ceiling, so a failed record is tried
     * again at least once an hour, and the doubling of the backoff stays far from an overflow.
     */
    public static final Duration MAX_RETRY_BACKOFF = Duration.ofHours(1);

    /** The most {@code maxAttempts}: an operational ceiling; {@code BLOCK} retries without limit anyway. */
    public static final int MAX_MAX_ATTEMPTS = 1000;

    /** The default of {@code leaseDuration}. */
    public static final Duration DEFAULT_LEASE_DURATION = Duration.ofSeconds(30);

    /** The shortest {@code leaseDuration}. */
    public static final Duration MIN_LEASE_DURATION = Duration.ofSeconds(5);

    /** The longest {@code leaseDuration}: the shards of a node that died stay unread this long. */
    public static final Duration MAX_LEASE_DURATION = Duration.ofMinutes(10);

    /** The default of {@code shardRefreshInterval}. */
    public static final Duration DEFAULT_SHARD_REFRESH_INTERVAL = Duration.ofSeconds(60);

    /** The shortest {@code shardRefreshInterval}. */
    public static final Duration MIN_SHARD_REFRESH_INTERVAL = Duration.ofSeconds(1);

    /** The longest {@code shardRefreshInterval}: new shards after a resharding are read this late. */
    public static final Duration MAX_SHARD_REFRESH_INTERVAL = Duration.ofHours(1);

    /**
     * The default of {@code clockSkewMargin}: the start time of a {@code LATEST} shard is taken this much before the
     * clock of the node, so that a node clock ahead of AWS by less than this loses no record.
     */
    public static final Duration DEFAULT_CLOCK_SKEW_MARGIN = Duration.ofMinutes(5);

    /** The longest {@code clockSkewMargin}. */
    public static final Duration MAX_CLOCK_SKEW_MARGIN = Duration.ofHours(1);

    /** The default of {@code maxShards}. */
    public static final int DEFAULT_MAX_SHARDS = 100;

    /** The largest {@code maxShards}. */
    public static final int MAX_MAX_SHARDS = 1000;

    private final String name;
    private final String connection;
    private final String stream;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final MessageSource businessKey;
    private final Map<String, MessageSource> correlationKeys;
    private final Map<String, MessageSource> variables;
    private final BodyFormat bodyFormat;
    private final StartPosition startPosition;
    private final int maxRecords;
    private final Duration pollInterval;
    private final Duration retryBackoff;
    private final Duration maxRetryBackoff;
    private final int maxAttempts;
    private final FailureHandling onFailure;
    private final long maxBodyBytes;
    private final int maxJsonDepth;
    private final boolean deduplicate;
    private final Duration leaseDuration;
    private final Duration shardRefreshInterval;
    private final Duration clockSkewMargin;
    private final int maxShards;

    private InboundSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        String streamName = blankToNull(b.stream);
        if (streamName == null) {
            throw invalid(name, "stream is required");
        }
        try {
            this.stream = StreamNames.check(streamName);
        } catch (IllegalArgumentException e) {
            throw invalid(name, "stream: " + e.getMessage());
        }
        if (b.action == null) {
            throw invalid(name, "action is required (START_PROCESS, CORRELATE_MESSAGE or START_BY_MESSAGE)");
        }
        this.action = b.action;
        this.tenantId = blankToNull(b.tenantId);
        if (b.bodyFormat == null) {
            throw invalid(name, "bodyFormat must be JSON, TEXT or BASE64");
        }
        this.bodyFormat = b.bodyFormat;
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
                // delivery fails in the engine, with one the record reaches whichever instance happens to wait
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
            throw invalid(name, "the variable name '" + EVENT_ID_VARIABLE + "' is reserved for the record id");
        }
        for (MessageSource source : allSources()) {
            if (bodyFormat != BodyFormat.JSON && source.requiresJson()) {
                throw invalid(name, "source '%s' needs JSON, but bodyFormat is %s".formatted(source, bodyFormat));
            }
        }
        if (b.startPosition == null) {
            throw invalid(name, "startPosition must be LATEST or EARLIEST");
        }
        this.startPosition = b.startPosition;
        if (b.maxRecords < 1 || b.maxRecords > MAX_MAX_RECORDS) {
            throw invalid(name, "maxRecords must be between 1 and " + MAX_MAX_RECORDS + ", was " + b.maxRecords);
        }
        this.maxRecords = b.maxRecords;
        if (b.pollInterval == null
                || b.pollInterval.compareTo(MIN_POLL_INTERVAL) < 0
                || b.pollInterval.compareTo(MAX_POLL_INTERVAL) > 0) {
            throw invalid(
                    name,
                    "pollInterval must be between " + MIN_POLL_INTERVAL + " (a shard allows 5 reads per second) and "
                            + MAX_POLL_INTERVAL + ", was " + b.pollInterval);
        }
        this.pollInterval = b.pollInterval;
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
        if (b.onFailure == null) {
            throw invalid(name, "onFailure must be BLOCK or SKIP");
        }
        this.onFailure = b.onFailure;
        if (b.maxBodyBytes < 1 || b.maxBodyBytes > MAX_MAX_BODY_BYTES) {
            throw invalid(
                    name,
                    "maxBodyBytes must be between 1 and " + MAX_MAX_BODY_BYTES + " (the largest Kinesis record), was "
                            + b.maxBodyBytes);
        }
        this.maxBodyBytes = b.maxBodyBytes;
        if (b.maxJsonDepth < 1 || b.maxJsonDepth > MAX_MAX_JSON_DEPTH) {
            throw invalid(name, "maxJsonDepth must be between 1 and " + MAX_MAX_JSON_DEPTH + ", was " + b.maxJsonDepth);
        }
        this.maxJsonDepth = b.maxJsonDepth;
        this.deduplicate = b.deduplicate;
        if (b.leaseDuration == null
                || b.leaseDuration.compareTo(MIN_LEASE_DURATION) < 0
                || b.leaseDuration.compareTo(MAX_LEASE_DURATION) > 0) {
            throw invalid(
                    name,
                    "leaseDuration must be between " + MIN_LEASE_DURATION + " and " + MAX_LEASE_DURATION + ", was "
                            + b.leaseDuration);
        }
        // the lease is renewed once per poll round: a lease shorter than three rounds is lost when one round is late,
        // and another node would read a shard its owner still works on
        if (b.leaseDuration.compareTo(b.pollInterval.multipliedBy(3)) < 0) {
            throw invalid(
                    name,
                    "leaseDuration (" + b.leaseDuration + ") must be at least three times pollInterval ("
                            + b.pollInterval + "), or an owner loses its shards when one round is late");
        }
        this.leaseDuration = b.leaseDuration;
        if (b.shardRefreshInterval == null
                || b.shardRefreshInterval.compareTo(MIN_SHARD_REFRESH_INTERVAL) < 0
                || b.shardRefreshInterval.compareTo(MAX_SHARD_REFRESH_INTERVAL) > 0) {
            throw invalid(
                    name,
                    "shardRefreshInterval must be between " + MIN_SHARD_REFRESH_INTERVAL + " and "
                            + MAX_SHARD_REFRESH_INTERVAL + ", was " + b.shardRefreshInterval);
        }
        this.shardRefreshInterval = b.shardRefreshInterval;
        if (b.clockSkewMargin == null
                || b.clockSkewMargin.isNegative()
                || b.clockSkewMargin.compareTo(MAX_CLOCK_SKEW_MARGIN) > 0) {
            throw invalid(
                    name,
                    "clockSkewMargin must be between 0 and " + MAX_CLOCK_SKEW_MARGIN + ", was " + b.clockSkewMargin);
        }
        this.clockSkewMargin = b.clockSkewMargin;
        if (b.maxShards < 1 || b.maxShards > MAX_MAX_SHARDS) {
            throw invalid(name, "maxShards must be between 1 and " + MAX_MAX_SHARDS + ", was " + b.maxShards);
        }
        this.maxShards = b.maxShards;
    }

    /**
     * Starts a subscription with this name: unique among the engine's subscriptions (checked when the consumers start),
     * used in logs, thread names and as the key of the checkpoints.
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
            throw new IllegalArgumentException("Kinesis subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static void requirePositiveAtMost(String name, String setting, Duration value, Duration max) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(max) > 0) {
            throw invalid(name, setting + " must be positive and at most " + max + ", was " + value);
        }
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Kinesis subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The connection name, {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    public String stream() {
        return stream;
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

    public int maxRecords() {
        return maxRecords;
    }

    public Duration pollInterval() {
        return pollInterval;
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

    public int maxJsonDepth() {
        return maxJsonDepth;
    }

    public boolean deduplicate() {
        return deduplicate;
    }

    public Duration leaseDuration() {
        return leaseDuration;
    }

    public Duration shardRefreshInterval() {
        return shardRefreshInterval;
    }

    public int maxShards() {
        return maxShards;
    }

    /** How far before the node's clock the start time of a {@code LATEST} shard is put (see the README). */
    public Duration clockSkewMargin() {
        return clockSkewMargin;
    }

    @Override
    public String toString() {
        return "InboundSubscription[" + name + ": stream " + stream + " -> " + action
                + (processDefinitionKey != null ? " " + processDefinitionKey : " " + messageName) + "]";
    }

    /** Builds an {@link InboundSubscription}. */
    public static final class Builder {
        private final String name;
        private String connection;
        private String stream;
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private BodyFormat bodyFormat = BodyFormat.JSON;
        private StartPosition startPosition = StartPosition.LATEST;
        private int maxRecords = DEFAULT_MAX_RECORDS;
        private Duration pollInterval = DEFAULT_POLL_INTERVAL;
        private Duration retryBackoff = DEFAULT_RETRY_BACKOFF;
        private Duration maxRetryBackoff = DEFAULT_MAX_RETRY_BACKOFF;
        private int maxAttempts = DEFAULT_MAX_ATTEMPTS;
        private FailureHandling onFailure = FailureHandling.BLOCK;
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
        private int maxJsonDepth = DEFAULT_MAX_JSON_DEPTH;
        private boolean deduplicate = true;
        private Duration leaseDuration = DEFAULT_LEASE_DURATION;
        private Duration shardRefreshInterval = DEFAULT_SHARD_REFRESH_INTERVAL;
        private Duration clockSkewMargin = DEFAULT_CLOCK_SKEW_MARGIN;
        private int maxShards = DEFAULT_MAX_SHARDS;

        private Builder(String name) {
            this.name = name;
        }

        /** The connection name; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** The stream to consume. */
        public Builder stream(String stream) {
            this.stream = stream;
            return this;
        }

        /** What a record does in the engine; with {@link #processDefinitionKey} or {@link #messageName}. */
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

        /** The most records one read of a shard returns, 1 to {@value InboundSubscription#MAX_MAX_RECORDS}, default 100. */
        public Builder maxRecords(int maxRecords) {
            this.maxRecords = maxRecords;
            return this;
        }

        /** The time between two reads of a shard, 200 ms to 1 minute, default 1 second. */
        public Builder pollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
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

        /** The largest data blob of a record in bytes; a larger record is poison. Default 1 MiB. */
        public Builder maxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
            return this;
        }

        /** The deepest nesting of a JSON body, 1 to 1000, default 64; a deeper body is poison. */
        public Builder maxJsonDepth(int maxJsonDepth) {
            this.maxJsonDepth = maxJsonDepth;
            return this;
        }

        /** Drop a record whose instance a start route already started (default true); see the README. */
        public Builder deduplicate(boolean deduplicate) {
            this.deduplicate = deduplicate;
            return this;
        }

        /** How long a node owns a shard without renewing it, 5 seconds to 10 minutes, default 30 seconds. */
        public Builder leaseDuration(Duration leaseDuration) {
            this.leaseDuration = leaseDuration;
            return this;
        }

        /** How often the shard list is read again (resharding), 1 second to 1 hour, default 60 seconds. */
        public Builder shardRefreshInterval(Duration shardRefreshInterval) {
            this.shardRefreshInterval = shardRefreshInterval;
            return this;
        }

        /**
         * How far before the node's clock the start time of a {@code LATEST} shard is put, 0 to 1 hour, default 5
         * minutes. The start time is stored with the checkpoint and used when the iterator is built again before any
         * record was handled (another node took the shard over, the read failed, the iterator expired); Kinesis
         * compares it with its own arrival times. A larger margin hands records that arrived up to that long before
         * the start to the engine in that case; a node clock ahead of AWS by more than the margin loses records.
         */
        public Builder clockSkewMargin(Duration clockSkewMargin) {
            this.clockSkewMargin = clockSkewMargin;
            return this;
        }

        /** The most shards of the stream the consumer accepts, 1 to 1000, default 100. */
        public Builder maxShards(int maxShards) {
            this.maxShards = maxShards;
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
