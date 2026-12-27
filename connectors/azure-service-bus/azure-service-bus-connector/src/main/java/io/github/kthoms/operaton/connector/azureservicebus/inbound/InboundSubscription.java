/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Configuration of one inbound subscription: which Service Bus queue or topic subscription is consumed, what each
 * message does in the engine (start a process, correlate a message, or start a process through a message start event)
 * and how its content is mapped to the business key, correlation keys and variables. Immutable, thread-safe and
 * validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once, in peek-lock mode. A message is settled only after the engine call succeeded: it is
 * completed (removed from the entity), or, when it is poison, handled by {@link PoisonHandling}. After an engine
 * failure (no waiting instance for a correlation, an exception in the process, optimistic locking) the handler keeps the
 * message, with its lock renewed, for {@code retryBackoff} and then abandons it: Service Bus delivers it again, and
 * after the entity's {@code MaxDeliveryCount} deliveries moves it to the entity's dead-letter queue. A message that
 * cannot be decoded or mapped is poison at once. While a message is handled, the client renews its lock up to {@code
 * maxLockRenewal}; an engine call that takes longer is delivered again and runs twice.
 *
 * <p>For a session-enabled entity ({@code sessions}) the messages of one session are handled one at a time, in order;
 * {@code maxConcurrentSessions} sets how many sessions are served at once, and {@code concurrency} must stay 1.
 */
public final class InboundSubscription {

    /** The longest business key: the width of the engine's business key column. */
    public static final int MAX_BUSINESS_KEY_LENGTH = 255;

    /**
     * The largest {@code maxBodyBytes}: 100 MB, the largest message Service Bus accepts (Premium tier; Standard allows
     * 256 KB), see https://learn.microsoft.com/azure/service-bus-messaging/service-bus-quotas. No message the service
     * delivers can be larger.
     */
    public static final long MAX_MAX_BODY_BYTES = 100_000_000L;

    /**
     * The largest {@code prefetchCount}: an operational ceiling, the same as the Event Hubs connector's. The SDK sets
     * no maximum, but every prefetched message is locked at the service while it waits and its lock is not renewed.
     */
    public static final int MAX_PREFETCH_COUNT = 8000;

    /**
     * The largest {@code concurrency} and {@code maxConcurrentSessions}: an operational ceiling, the SDK sets no
     * maximum. Each is a handler thread (and an engine transaction) held at once.
     */
    public static final int MAX_CONCURRENCY = 1000;

    /** The default of {@link #maxBodyBytes()}: 10 MiB. */
    public static final long DEFAULT_MAX_BODY_BYTES = 10L * 1024 * 1024;

    /** The default of {@link #retryBackoff()}. */
    public static final Duration DEFAULT_RETRY_BACKOFF = Duration.ofSeconds(5);

    private final String name;
    private final String connection;
    private final String queue;
    private final String topic;
    private final String subscription;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final MessageSource businessKey;
    private final Map<String, MessageSource> correlationKeys;
    private final Map<String, MessageSource> variables;
    private final BodyFormat bodyFormat;
    private final int concurrency;
    private final int prefetchCount;
    private final Duration maxLockRenewal;
    private final Duration retryBackoff;
    private final boolean sessions;
    private final int maxConcurrentSessions;
    private final PoisonHandling onPoison;
    private final long maxBodyBytes;

    private InboundSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        this.queue = blankToNull(b.queue);
        this.topic = blankToNull(b.topic);
        this.subscription = blankToNull(b.subscription);
        if (queue != null && (topic != null || subscription != null)) {
            throw invalid(name, "a queue and a topic subscription are mutually exclusive");
        }
        if (queue == null && (topic == null || subscription == null)) {
            throw invalid(name, "set either queue, or topic and subscription");
        }
        this.action = Objects.requireNonNull(b.action, "action");
        this.tenantId = blankToNull(b.tenantId);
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
                // delivery fails in the engine, with one the message reaches whichever instance happens to wait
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
        for (MessageSource source : allSources()) {
            if (bodyFormat == BodyFormat.TEXT && source.requiresJson()) {
                throw invalid(name, "source '%s' needs JSON, but bodyFormat is TEXT".formatted(source));
            }
        }
        if (b.concurrency < 1 || b.concurrency > MAX_CONCURRENCY) {
            throw invalid(name, "concurrency must be between 1 and " + MAX_CONCURRENCY + ", was " + b.concurrency);
        }
        if (b.sessions && b.concurrency != 1) {
            // the client's concurrency is per session: more than one handler would take the messages of one session
            // out of order
            throw invalid(
                    name,
                    "with sessions=true the messages of a session are handled one at a time to keep their order:"
                            + " concurrency must be 1, use maxConcurrentSessions to serve several sessions at once");
        }
        this.concurrency = b.concurrency;
        if (b.prefetchCount < 0 || b.prefetchCount > MAX_PREFETCH_COUNT) {
            throw invalid(
                    name, "prefetch-count must be between 0 and " + MAX_PREFETCH_COUNT + ", was " + b.prefetchCount);
        }
        this.prefetchCount = b.prefetchCount;
        if (b.maxLockRenewal == null
                || b.maxLockRenewal.isNegative()
                || b.maxLockRenewal.compareTo(Duration.ofHours(24)) > 0) {
            throw invalid(name, "max-lock-renewal must be between 0 (no renewal) and 24 hours");
        }
        this.maxLockRenewal = b.maxLockRenewal;
        if (b.retryBackoff == null || b.retryBackoff.isNegative()) {
            throw invalid(name, "retry-backoff must not be negative");
        }
        if (b.retryBackoff.compareTo(b.maxLockRenewal) > 0) {
            // the message is held for the backoff with its lock renewed; without renewal the lock would expire
            throw invalid(
                    name,
                    ("retry-backoff (%s) must not exceed max-lock-renewal (%s): the message is held, with its lock"
                                    + " renewed, for the backoff")
                            .formatted(b.retryBackoff, b.maxLockRenewal));
        }
        this.retryBackoff = b.retryBackoff;
        this.sessions = b.sessions;
        if (b.maxConcurrentSessions < 1 || b.maxConcurrentSessions > MAX_CONCURRENCY) {
            throw invalid(
                    name,
                    "max-concurrent-sessions must be between 1 and " + MAX_CONCURRENCY + ", was "
                            + b.maxConcurrentSessions);
        }
        if (!sessions && b.maxConcurrentSessions != 1) {
            throw invalid(name, "max-concurrent-sessions needs sessions=true");
        }
        this.maxConcurrentSessions = b.maxConcurrentSessions;
        this.onPoison = Objects.requireNonNull(b.onPoison, "onPoison");
        if (b.maxBodyBytes < 1 || b.maxBodyBytes > MAX_MAX_BODY_BYTES) {
            throw invalid(
                    name,
                    "max-body-bytes must be between 1 and " + MAX_MAX_BODY_BYTES
                            + " (the largest message Service Bus accepts), was " + b.maxBodyBytes);
        }
        this.maxBodyBytes = b.maxBodyBytes;
    }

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
            throw new IllegalArgumentException("Service Bus subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Service Bus subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The Azure Service Bus connection, {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    /** The queue to receive from, {@code null} for a topic subscription. */
    public String queue() {
        return queue;
    }

    /** The topic of the subscription, {@code null} for a queue. */
    public String topic() {
        return topic;
    }

    /** The subscription of the topic, {@code null} for a queue. */
    public String subscription() {
        return subscription;
    }

    /** The entity as text: the queue name, or {@code <topic>/<subscription>}. */
    public String entity() {
        return queue != null ? queue : topic + "/" + subscription;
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

    /** The business key source, {@code null} when none. */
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

    /** Number of messages handled at the same time; always 1 for a session-enabled entity. */
    public int concurrency() {
        return concurrency;
    }

    /** How many messages the client fetches ahead; 0 fetches only when a handler is free. */
    public int prefetchCount() {
        return prefetchCount;
    }

    /** The longest the lock of a message in progress is renewed: the longest engine call. Zero: no renewal. */
    public Duration maxLockRenewal() {
        return maxLockRenewal;
    }

    /**
     * How long the message of a failed engine call is held (its lock renewed) before it is abandoned and delivered
     * again; zero abandons at once. The handler thread waits during this time.
     */
    public Duration retryBackoff() {
        return retryBackoff;
    }

    /** Whether the entity requires sessions. */
    public boolean sessions() {
        return sessions;
    }

    /** Number of sessions served at the same time, 1 unless {@link #sessions()}. */
    public int maxConcurrentSessions() {
        return maxConcurrentSessions;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** Largest body accepted; a larger message is poison and is not decoded. */
    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    /**
     * Builder; not thread-safe. Defaults: JSON bodies, concurrency 1, no prefetch, lock renewal for up to 5 minutes, a
     * retry backoff of 5 seconds, no sessions, poison messages dead-lettered.
     */
    public static final class Builder {
        private final String name;
        private String connection;
        private String queue;
        private String topic;
        private String subscription;
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private BodyFormat bodyFormat = BodyFormat.JSON;
        private int concurrency = 1;
        private int prefetchCount;
        private Duration maxLockRenewal = Duration.ofMinutes(5);
        private Duration retryBackoff = DEFAULT_RETRY_BACKOFF;
        private boolean sessions;
        private int maxConcurrentSessions = 1;
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;

        private Builder(String name) {
            this.name = name;
        }

        /** The Azure Service Bus connection; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** Receive from this queue (instead of a topic subscription). */
        public Builder queue(String queue) {
            this.queue = queue;
            return this;
        }

        /** Receive from this subscription of a topic (instead of a queue). */
        public Builder topicSubscription(String topic, String subscription) {
            this.topic = topic;
            this.subscription = subscription;
            return this;
        }

        public Builder topic(String topic) {
            this.topic = topic;
            return this;
        }

        public Builder subscription(String subscription) {
            this.subscription = subscription;
            return this;
        }

        /** Start a process instance of this definition key per message. */
        public Builder startProcess(String processDefinitionKey) {
            this.action = InboundAction.START_PROCESS;
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate this message to a waiting instance per Service Bus message. */
        public Builder correlateMessage(String messageName) {
            this.action = InboundAction.CORRELATE_MESSAGE;
            this.messageName = messageName;
            return this;
        }

        /** Start a process through the message start event of this message per Service Bus message. */
        public Builder startByMessage(String messageName) {
            this.action = InboundAction.START_BY_MESSAGE;
            this.messageName = messageName;
            return this;
        }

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

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        /** Source expression of the business key (start: the new instance's, correlate: the target's). */
        public Builder businessKey(String source) {
            this.businessKey = source;
            return this;
        }

        /** A correlation key: the target instance must have this variable equal to the source's value. */
        public Builder correlationKey(String variable, String source) {
            this.correlationKeys.put(variable, source);
            return this;
        }

        public Builder correlationKeys(Map<String, String> sources) {
            this.correlationKeys.putAll(sources);
            return this;
        }

        /** A process variable to set from a source. Without any, {@code payload} is set to the whole body. */
        public Builder variable(String variable, String source) {
            this.variables.put(variable, source);
            return this;
        }

        public Builder variables(Map<String, String> sources) {
            this.variables.putAll(sources);
            return this;
        }

        public Builder bodyFormat(BodyFormat bodyFormat) {
            this.bodyFormat = Objects.requireNonNull(bodyFormat, "bodyFormat");
            return this;
        }

        /** Number of messages handled at the same time; default 1, and 1 for a session-enabled entity. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        /** Messages fetched ahead of the handlers; default 0. */
        public Builder prefetchCount(int prefetchCount) {
            this.prefetchCount = prefetchCount;
            return this;
        }

        /** Longest renewal of the message lock, 0 to 24 hours; default 5 minutes. */
        public Builder maxLockRenewal(Duration maxLockRenewal) {
            this.maxLockRenewal = maxLockRenewal;
            return this;
        }

        /**
         * How long the message of a failed engine call is held before it is abandoned, 0 (at once) up to {@code
         * maxLockRenewal}; default 5 seconds.
         */
        public Builder retryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
            return this;
        }

        /** The entity requires sessions (it was created with sessions enabled); default false. */
        public Builder sessions(boolean sessions) {
            this.sessions = sessions;
            return this;
        }

        /** Sessions served at the same time (needs {@code sessions}); default 1. */
        public Builder maxConcurrentSessions(int maxConcurrentSessions) {
            this.maxConcurrentSessions = maxConcurrentSessions;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** Largest body accepted, default 10 MiB; a larger message is poison. */
        public Builder maxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the subscription is invalid
         */
        public InboundSubscription build() {
            return new InboundSubscription(this);
        }
    }
}
