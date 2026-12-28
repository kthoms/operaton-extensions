/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.QueueNames;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Configuration of one inbound subscription: which queue is consumed, what each message does in the engine (start a
 * process, correlate a message, or start a process through a message start event) and how its content is mapped to the
 * business key, correlation keys and variables. Immutable, thread-safe and validated on construction ({@link
 * #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once. The consumer polls the queue: a received message is invisible to other consumers for the
 * {@code visibilityTimeout} and is deleted only after the engine call succeeded. After an engine failure (no waiting
 * instance for a correlation, an exception in the process, optimistic locking) the message is made visible again after
 * {@code retryBackoff}; the service counts every receive, and a message received more than {@code maxDequeueCount} times
 * is poison and handled by {@link PoisonHandling}. A message that cannot be decoded or mapped is poison at once. An engine
 * call that takes longer than the visibility timeout is delivered again and runs twice: the consumer does not extend the
 * visibility timeout. Queue Storage does not guarantee first-in-first-out order.
 */
public final class InboundSubscription {

    /** The longest business key: the width of the engine's business key column. */
    public static final int MAX_BUSINESS_KEY_LENGTH = 255;

    /** The largest {@code concurrency}: an operational ceiling; each is a polling thread and an engine transaction. */
    public static final int MAX_CONCURRENCY = 64;

    /** The largest {@code maxDequeueCount}: an operational ceiling. */
    public static final int MAX_MAX_DEQUEUE_COUNT = 1000;

    /** The largest {@code maxJsonDepth}: Jackson's own default limit. */
    public static final int MAX_JSON_DEPTH = 1000;

    /** The default of {@link #maxJsonDepth()}. */
    public static final int DEFAULT_MAX_JSON_DEPTH = 64;

    /** The longest {@code visibilityTimeout} and {@code retryBackoff}: 7 days, the limit of the service. */
    public static final Duration MAX_VISIBILITY = Duration.ofDays(7);

    /** The default of {@link #visibilityTimeout()}. */
    public static final Duration DEFAULT_VISIBILITY_TIMEOUT = Duration.ofSeconds(60);

    /** The default of {@link #retryBackoff()}. */
    public static final Duration DEFAULT_RETRY_BACKOFF = Duration.ofSeconds(10);

    /** The default of {@link #pollInterval()}. */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(2);

    private final String name;
    private final String connection;
    private final String queue;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final MessageSource businessKey;
    private final Map<String, MessageSource> correlationKeys;
    private final Map<String, MessageSource> variables;
    private final BodyFormat bodyFormat;
    private final int concurrency;
    private final int batchSize;
    private final Duration visibilityTimeout;
    private final Duration pollInterval;
    private final Duration retryBackoff;
    private final int maxDequeueCount;
    private final PoisonHandling onPoison;
    private final String poisonQueue;
    private final int maxJsonDepth;
    private final ObjectMapper jsonReader;

    private InboundSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        this.queue = blankToNull(b.queue);
        if (queue == null) {
            throw invalid(name, "queue is required");
        }
        try {
            QueueNames.check(queue);
        } catch (IllegalArgumentException e) {
            throw invalid(name, "queue: " + e.getMessage());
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
        this.concurrency = b.concurrency;
        if (b.batchSize < 1 || b.batchSize > QueueConnectionConfig.SERVICE_MAX_MESSAGES) {
            throw invalid(
                    name,
                    "batch-size must be between 1 and " + QueueConnectionConfig.SERVICE_MAX_MESSAGES + ", was "
                            + b.batchSize);
        }
        this.batchSize = b.batchSize;
        if (b.visibilityTimeout == null
                || b.visibilityTimeout.compareTo(Duration.ofSeconds(1)) < 0
                || b.visibilityTimeout.compareTo(MAX_VISIBILITY) > 0) {
            throw invalid(name, "visibility-timeout must be between 1 second and 7 days");
        }
        this.visibilityTimeout = b.visibilityTimeout;
        if (b.pollInterval == null
                || b.pollInterval.compareTo(Duration.ofMillis(10)) < 0
                || b.pollInterval.compareTo(Duration.ofMinutes(5)) > 0) {
            throw invalid(name, "poll-interval must be between 10 milliseconds and 5 minutes");
        }
        this.pollInterval = b.pollInterval;
        if (b.retryBackoff == null || b.retryBackoff.isNegative() || b.retryBackoff.compareTo(MAX_VISIBILITY) > 0) {
            throw invalid(name, "retry-backoff must be between 0 and 7 days");
        }
        this.retryBackoff = b.retryBackoff;
        if (b.maxDequeueCount < 1 || b.maxDequeueCount > MAX_MAX_DEQUEUE_COUNT) {
            throw invalid(
                    name,
                    "max-dequeue-count must be between 1 and " + MAX_MAX_DEQUEUE_COUNT + ", was " + b.maxDequeueCount);
        }
        this.maxDequeueCount = b.maxDequeueCount;
        this.onPoison = Objects.requireNonNull(b.onPoison, "onPoison");
        String poison = blankToNull(b.poisonQueue);
        if (onPoison == PoisonHandling.POISON_QUEUE) {
            poison = poison != null ? poison : queue + "-poison";
            try {
                QueueNames.check(poison);
            } catch (IllegalArgumentException e) {
                throw invalid(name, "poison-queue: " + e.getMessage());
            }
            if (poison.equals(queue)) {
                throw invalid(name, "poison-queue must differ from the queue");
            }
        } else if (poison != null) {
            throw invalid(name, "poison-queue needs on-poison POISON_QUEUE");
        }
        this.poisonQueue = poison;
        if (b.maxJsonDepth < 1 || b.maxJsonDepth > MAX_JSON_DEPTH) {
            throw invalid(name, "max-json-depth must be between 1 and " + MAX_JSON_DEPTH + ", was " + b.maxJsonDepth);
        }
        this.maxJsonDepth = b.maxJsonDepth;
        this.jsonReader = new ObjectMapper(JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(maxJsonDepth)
                        .build())
                .build());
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
            throw new IllegalArgumentException("Queue Storage subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Queue Storage subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The connection, {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    /** The queue to receive from. */
    public String queue() {
        return queue;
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

    /** Number of polling threads, each handling one message at a time. */
    public int concurrency() {
        return concurrency;
    }

    /** How many messages one receive asks for, 1 to 32. */
    public int batchSize() {
        return batchSize;
    }

    /**
     * How long a received message is invisible to other consumers; also the time the engine call of that message (and of
     * the messages before it in its batch) may take before the message is delivered again.
     */
    public Duration visibilityTimeout() {
        return visibilityTimeout;
    }

    /** How long a poller waits after a receive that found no message. */
    public Duration pollInterval() {
        return pollInterval;
    }

    /** After how long the message of a failed engine call is visible again; zero makes it visible at once. */
    public Duration retryBackoff() {
        return retryBackoff;
    }

    /** A message received more often than this is poison. */
    public int maxDequeueCount() {
        return maxDequeueCount;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The queue poison messages are added to, {@code null} unless {@link #onPoison()} is {@code POISON_QUEUE}. */
    public String poisonQueue() {
        return poisonQueue;
    }

    /** The deepest JSON nesting of a body that is read. */
    public int maxJsonDepth() {
        return maxJsonDepth;
    }

    /** Reads bodies as JSON with the nesting limit of this subscription. Not API. */
    ObjectMapper jsonReader() {
        return jsonReader;
    }

    /**
     * Builder; not thread-safe. Defaults: JSON bodies, one polling thread, batches of 10, a visibility timeout of 60
     * seconds, a poll interval of 2 seconds, a retry backoff of 10 seconds, a maximum dequeue count of 5, poison messages
     * added to {@code <queue>-poison}, a JSON depth limit of 64.
     */
    public static final class Builder {
        private final String name;
        private String connection;
        private String queue;
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private BodyFormat bodyFormat = BodyFormat.JSON;
        private int concurrency = 1;
        private int batchSize = 10;
        private Duration visibilityTimeout = DEFAULT_VISIBILITY_TIMEOUT;
        private Duration pollInterval = DEFAULT_POLL_INTERVAL;
        private Duration retryBackoff = DEFAULT_RETRY_BACKOFF;
        private int maxDequeueCount = 5;
        private PoisonHandling onPoison = PoisonHandling.POISON_QUEUE;
        private String poisonQueue;
        private int maxJsonDepth = DEFAULT_MAX_JSON_DEPTH;

        private Builder(String name) {
            this.name = name;
        }

        /** The connection; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** Receive from this queue. */
        public Builder queue(String queue) {
            this.queue = queue;
            return this;
        }

        /** Start a process instance of this definition key per message. */
        public Builder startProcess(String processDefinitionKey) {
            this.action = InboundAction.START_PROCESS;
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate this message name to a waiting instance per queue message. */
        public Builder correlateMessage(String messageName) {
            this.action = InboundAction.CORRELATE_MESSAGE;
            this.messageName = messageName;
            return this;
        }

        /** Start a process through the message start event of this message name per queue message. */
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

        /** Number of polling threads; default 1, at most 64. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        /** Messages one receive asks for, 1 to 32; default 10. */
        public Builder batchSize(int batchSize) {
            this.batchSize = batchSize;
            return this;
        }

        /** How long a received message is invisible, 1 second to 7 days; default 60 seconds. */
        public Builder visibilityTimeout(Duration visibilityTimeout) {
            this.visibilityTimeout = visibilityTimeout;
            return this;
        }

        /** How long a poller waits after an empty receive, 10 milliseconds to 5 minutes; default 2 seconds. */
        public Builder pollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
            return this;
        }

        /** After how long the message of a failed engine call is visible again, 0 to 7 days; default 10 seconds. */
        public Builder retryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
            return this;
        }

        /** A message received more often than this is poison, 1 to 1000; default 5. */
        public Builder maxDequeueCount(int maxDequeueCount) {
            this.maxDequeueCount = maxDequeueCount;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** The poison queue; default {@code <queue>-poison}. Only with {@code POISON_QUEUE}. */
        public Builder poisonQueue(String poisonQueue) {
            this.poisonQueue = poisonQueue;
            return this;
        }

        /** The deepest JSON nesting of a body that is read, 1 to 1000; default 64. */
        public Builder maxJsonDepth(int maxJsonDepth) {
            this.maxJsonDepth = maxJsonDepth;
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
