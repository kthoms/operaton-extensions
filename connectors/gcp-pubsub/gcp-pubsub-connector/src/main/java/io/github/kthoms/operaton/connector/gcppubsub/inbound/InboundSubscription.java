/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Configuration of one inbound subscription: which Pub/Sub pull subscription is consumed, what each message does in
 * the engine (start a process or correlate a message) and how its content is mapped to the business key, correlation
 * keys and variables. Immutable, thread-safe and validated on construction ({@link #builder(String)}): an invalid
 * subscription never starts.
 *
 * <p>Delivery is at-least-once. A message is acknowledged only after the engine call succeeded (or the message was
 * dead-lettered or dropped as poison). An engine failure (no matching process for a message, an exception in the
 * process, optimistic locking) negatively acknowledges the message: Pub/Sub redelivers it according to the
 * subscription's retry policy (minimum and maximum backoff, configured on the subscription in Google Cloud), until it
 * succeeds or until the subscription's dead-letter policy ({@code maxDeliveryAttempts}) moves it to its dead-letter
 * topic. Without a dead-letter policy, a message whose engine call keeps failing is redelivered forever. A message
 * that cannot be decoded or mapped is poison at once and is handled by {@link PoisonHandling}.
 */
public final class InboundSubscription {

    private final String name;
    private final String connection;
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
    private final int maxOutstandingMessages;
    private final Duration maxAckExtension;
    private final PoisonHandling onPoison;
    private final String deadLetterTopic;

    private InboundSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        this.subscription = requireText(b.subscription, "subscription");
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
        }
        if (b.concurrency < 1) {
            throw invalid(name, "concurrency must be at least 1");
        }
        this.concurrency = b.concurrency;
        if (b.maxOutstandingMessages < b.concurrency) {
            throw invalid(
                    name,
                    "maxOutstandingMessages (%d) must be at least the concurrency (%d)"
                            .formatted(b.maxOutstandingMessages, b.concurrency));
        }
        this.maxOutstandingMessages = b.maxOutstandingMessages;
        if (b.maxAckExtension == null
                || b.maxAckExtension.compareTo(Duration.ofSeconds(10)) < 0
                || b.maxAckExtension.compareTo(Duration.ofHours(1)) > 0) {
            throw invalid(name, "maxAckExtension must be between 10 seconds and 1 hour");
        }
        this.maxAckExtension = b.maxAckExtension;
        this.deadLetterTopic = blankToNull(b.deadLetterTopic);
        this.onPoison = b.onPoison != null
                ? b.onPoison
                : (deadLetterTopic != null ? PoisonHandling.DEAD_LETTER : PoisonHandling.DROP);
        if (onPoison == PoisonHandling.DEAD_LETTER && deadLetterTopic == null) {
            throw invalid(name, "onPoison DEAD_LETTER requires deadLetterTopic");
        }
        if (onPoison != PoisonHandling.DEAD_LETTER && deadLetterTopic != null) {
            throw invalid(name, "deadLetterTopic is set, but onPoison is " + onPoison);
        }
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
            throw new IllegalArgumentException("Pub/Sub subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Pub/Sub subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The Google Cloud connection, {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    /** The subscription to pull: a short name or {@code projects/<project>/subscriptions/<subscription>}. */
    public String subscription() {
        return subscription;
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

    /** Number of messages handled at the same time (handler threads). */
    public int concurrency() {
        return concurrency;
    }

    /** Most messages received but not yet acknowledged; the subscriber pauses pulling at this number. */
    public int maxOutstandingMessages() {
        return maxOutstandingMessages;
    }

    /** The longest the acknowledgement deadline of a message in progress is extended: the longest engine call. */
    public Duration maxAckExtension() {
        return maxAckExtension;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The dead-letter topic for poison messages, {@code null} unless {@link #onPoison()} is {@code DEAD_LETTER}. */
    public String deadLetterTopic() {
        return deadLetterTopic;
    }

    /**
     * Builder; not thread-safe. Defaults: JSON bodies, concurrency 1, at most 100 outstanding messages, 10 minutes of
     * acknowledgement deadline extension, poison messages dropped (or dead-lettered when a dead-letter topic is set).
     */
    public static final class Builder {
        private final String name;
        private String connection;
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
        private int maxOutstandingMessages = 100;
        private Duration maxAckExtension = Duration.ofMinutes(10);
        private PoisonHandling onPoison;
        private String deadLetterTopic;

        private Builder(String name) {
            this.name = name;
        }

        /** The Google Cloud connection; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** The pull subscription to consume: a short name or a full name. */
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

        /** Correlate this message per Pub/Sub message. */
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

        /** Number of messages handled at the same time; default 1. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        /** Most unacknowledged messages held by the subscriber; default 100, at least the concurrency. */
        public Builder maxOutstandingMessages(int maxOutstandingMessages) {
            this.maxOutstandingMessages = maxOutstandingMessages;
            return this;
        }

        /** Longest extension of the acknowledgement deadline, 10 seconds to 1 hour; default 10 minutes. */
        public Builder maxAckExtension(Duration maxAckExtension) {
            this.maxAckExtension = maxAckExtension;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = onPoison;
            return this;
        }

        /** The dead-letter topic (name or full name) for poison messages; implies {@code DEAD_LETTER}. */
        public Builder deadLetterTopic(String deadLetterTopic) {
            this.deadLetterTopic = deadLetterTopic;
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
