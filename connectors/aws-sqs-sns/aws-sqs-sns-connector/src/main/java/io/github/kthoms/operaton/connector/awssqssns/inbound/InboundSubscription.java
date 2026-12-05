/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound subscription: which SQS queue is polled and what each message does in the engine. Immutable and
 * validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once. A message is deleted from the queue only after the engine call succeeded (or the
 * message was dead-lettered or dropped as poison). An engine failure (no matching process for a message, an exception
 * in the process, optimistic locking) leaves the message on the queue: it becomes visible again after the retry
 * backoff and is received again, until it succeeds, until {@code maxAttempts} receives were used (then it is poison),
 * or, independently, until the queue's own redrive policy moves it to its dead-letter queue after the queue's
 * {@code maxReceiveCount}. A message that cannot be decoded or mapped is poison at once.
 */
public final class InboundSubscription {

    /** The longest long-poll wait SQS allows. */
    public static final Duration MAX_WAIT_TIME = Duration.ofSeconds(20);

    /** SQS allows at most 12 hours of visibility timeout. */
    public static final Duration MAX_VISIBILITY_TIMEOUT = Duration.ofHours(12);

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
    private final MessageEnvelope envelope;
    private final int concurrency;
    private final int maxMessages;
    private final Duration waitTime;
    private final Duration visibilityTimeout;
    private final PoisonHandling onPoison;
    private final String deadLetterQueue;
    private final int maxAttempts;
    private final Duration retryBackoff;
    private final Duration errorBackoff;

    private InboundSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        this.queue = requireText(b.queue, "queue");
        this.action = Objects.requireNonNull(b.action, "action");
        this.tenantId = blankToNull(b.tenantId);
        this.bodyFormat = b.bodyFormat;
        this.envelope = b.envelope;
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
                throw invalid(name, "action CORRELATE_MESSAGE requires messageName");
            }
            if (b.processDefinitionKey != null && !b.processDefinitionKey.isBlank()) {
                throw invalid(name, "action CORRELATE_MESSAGE does not take a processDefinitionKey");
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
            if (envelope != MessageEnvelope.SNS && source.requiresSnsEnvelope()) {
                throw invalid(name, "source '%s' needs the SNS envelope, but envelope is RAW".formatted(source));
            }
        }
        if (b.concurrency < 1) {
            throw invalid(name, "concurrency must be at least 1");
        }
        this.concurrency = b.concurrency;
        if (b.maxMessages < 1 || b.maxMessages > 10) {
            throw invalid(name, "maxMessages must be between 1 and 10");
        }
        this.maxMessages = b.maxMessages;
        if (b.waitTime == null || b.waitTime.isNegative() || b.waitTime.compareTo(MAX_WAIT_TIME) > 0) {
            throw invalid(name, "waitTime must be between 0 and 20 seconds");
        }
        if (b.waitTime.toMillis() % 1000 != 0) {
            throw invalid(name, "waitTime must be a whole number of seconds");
        }
        this.waitTime = b.waitTime;
        if (b.visibilityTimeout != null) {
            if (b.visibilityTimeout.compareTo(Duration.ofSeconds(1)) < 0
                    || b.visibilityTimeout.compareTo(MAX_VISIBILITY_TIMEOUT) > 0) {
                throw invalid(name, "visibilityTimeout must be between 1 second and 12 hours");
            }
            if (b.visibilityTimeout.toMillis() % 1000 != 0) {
                throw invalid(name, "visibilityTimeout must be a whole number of seconds");
            }
        }
        this.visibilityTimeout = b.visibilityTimeout;
        this.deadLetterQueue = blankToNull(b.deadLetterQueue);
        this.onPoison = b.onPoison != null
                ? b.onPoison
                : (deadLetterQueue != null ? PoisonHandling.DEAD_LETTER : PoisonHandling.DELETE);
        if (onPoison == PoisonHandling.DEAD_LETTER && deadLetterQueue == null) {
            throw invalid(name, "onPoison DEAD_LETTER requires deadLetterQueue");
        }
        if (onPoison == PoisonHandling.DELETE && deadLetterQueue != null) {
            throw invalid(name, "deadLetterQueue is set, but onPoison is DELETE");
        }
        if (b.maxAttempts < 0) {
            throw invalid(name, "maxAttempts must not be negative (0 = without limit)");
        }
        this.maxAttempts = b.maxAttempts;
        this.retryBackoff = wholeSeconds(b.retryBackoff, "retryBackoff", Duration.ZERO);
        this.errorBackoff = wholeSeconds(b.errorBackoff, "errorBackoff", Duration.ofSeconds(1));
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

    private Duration wholeSeconds(Duration duration, String what, Duration minimum) {
        if (duration == null || duration.compareTo(minimum) < 0) {
            throw invalid(name, what + " must be at least " + minimum);
        }
        if (duration.toMillis() % 1000 != 0) {
            throw invalid(name, what + " must be a whole number of seconds");
        }
        return duration;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static String requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("SQS subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("SQS subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The AWS connection, {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    /** The queue name or URL. */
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

    public MessageEnvelope envelope() {
        return envelope;
    }

    /** Number of polling threads. */
    public int concurrency() {
        return concurrency;
    }

    /** Most messages per receive call (1 to 10). */
    public int maxMessages() {
        return maxMessages;
    }

    /** Long-poll wait of one receive call. */
    public Duration waitTime() {
        return waitTime;
    }

    /** The visibility timeout set on received messages, {@code null} for the queue's own. */
    public Duration visibilityTimeout() {
        return visibilityTimeout;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The dead-letter queue name or URL, {@code null} unless {@link #onPoison()} is {@code DEAD_LETTER}. */
    public String deadLetterQueue() {
        return deadLetterQueue;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /** How long a message whose engine call failed stays invisible before it is received again. */
    public Duration retryBackoff() {
        return retryBackoff;
    }

    /** How long a polling thread waits after a failed receive call. */
    public Duration errorBackoff() {
        return errorBackoff;
    }

    /**
     * Builder; not thread-safe. Defaults: JSON bodies without envelope, concurrency 1, up to 10 messages per receive,
     * 20 second long poll, the queue's visibility timeout, poison messages deleted (or dead-lettered when a
     * dead-letter queue is set), unlimited attempts, retry after 5 seconds, 5 seconds pause after a receive error.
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
        private MessageEnvelope envelope = MessageEnvelope.RAW;
        private int concurrency = 1;
        private int maxMessages = 10;
        private Duration waitTime = MAX_WAIT_TIME;
        private Duration visibilityTimeout;
        private PoisonHandling onPoison;
        private String deadLetterQueue;
        private int maxAttempts;
        private Duration retryBackoff = Duration.ofSeconds(5);
        private Duration errorBackoff = Duration.ofSeconds(5);

        private Builder(String name) {
            this.name = name;
        }

        /** The AWS connection; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** The queue to poll: a name or a URL. */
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

        /** Correlate this message per SQS message. */
        public Builder correlateMessage(String messageName) {
            this.action = InboundAction.CORRELATE_MESSAGE;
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

        /** How the body is wrapped: {@code RAW} (default) or the {@code SNS} notification envelope. */
        public Builder envelope(MessageEnvelope envelope) {
            this.envelope = Objects.requireNonNull(envelope, "envelope");
            return this;
        }

        /** Number of polling threads for this subscription. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        public Builder maxMessages(int maxMessages) {
            this.maxMessages = maxMessages;
            return this;
        }

        /** Long-poll wait of one receive call, whole seconds from 0 to 20; default 20. */
        public Builder waitTime(Duration waitTime) {
            this.waitTime = waitTime;
            return this;
        }

        /** Visibility timeout of received messages, 1 second to 12 hours; default: the queue's setting. */
        public Builder visibilityTimeout(Duration visibilityTimeout) {
            this.visibilityTimeout = visibilityTimeout;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
            return this;
        }

        /** The dead-letter queue (name or URL) for poison messages; implies {@code DEAD_LETTER}. */
        public Builder deadLetterQueue(String deadLetterQueue) {
            this.deadLetterQueue = deadLetterQueue;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder retryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
            return this;
        }

        public Builder errorBackoff(Duration errorBackoff) {
            this.errorBackoff = errorBackoff;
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
