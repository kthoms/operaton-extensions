/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound subscription: which queue is consumed and what each message does in the engine. Immutable and
 * validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once with manual acknowledgement. A message is acknowledged only after the engine call
 * succeeded (or the message was dead-lettered or rejected as poison). An engine failure (no matching process for a
 * message, an exception in the process, optimistic locking) is retried in place, with exponential back-off between
 * the attempts ({@code initialBackoff}, multiplied by {@code backoffMultiplier}, capped at {@code maxBackoff}), up to
 * {@code maxAttempts}; then the message is poison. A message that cannot be decoded or mapped is poison at once.
 *
 * <p>Topology: the queue must exist unless {@code declareQueue} is set, which declares it (durable, with
 * {@code queueArguments}). Each {@link Binding} binds the queue to an exchange (declared, durable, when an exchange
 * type is given).
 */
public final class AmqpSubscription {

    /**
     * A binding of the queue to an exchange.
     *
     * @param exchange the exchange name
     * @param routingKey the binding key; empty for fanout exchanges
     * @param exchangeType {@code direct}, {@code topic}, {@code fanout} or {@code headers}: the exchange is declared
     *     (durable); {@code null} when it must already exist
     */
    public record Binding(String exchange, String routingKey, String exchangeType) {
        public Binding {
            if (exchange == null || exchange.isBlank()) {
                throw new IllegalArgumentException("AMQP subscription: a binding needs an exchange");
            }
            routingKey = routingKey == null ? "" : routingKey;
            if (exchangeType != null && exchangeType.isBlank()) {
                exchangeType = null;
            }
        }
    }

    private final String name;
    private final String broker;
    private final String queue;
    private final boolean declareQueue;
    private final Map<String, Object> queueArguments;
    private final List<Binding> bindings;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final ValueSource businessKey;
    private final Map<String, ValueSource> correlationKeys;
    private final Map<String, ValueSource> variables;
    private final ValueFormat valueFormat;
    private final int concurrency;
    private final int prefetch;
    private final PoisonHandling onPoison;
    private final String deadLetterExchange;
    private final String deadLetterRoutingKey;
    private final int maxAttempts;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    private AmqpSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.broker = blankToNull(b.broker);
        if (b.queue == null || b.queue.isBlank()) {
            throw invalid(name, "queue is required");
        }
        this.queue = b.queue;
        this.declareQueue = b.declareQueue;
        if (!declareQueue && !b.queueArguments.isEmpty()) {
            throw invalid(name, "queueArguments only apply when declareQueue is set");
        }
        this.queueArguments = Map.copyOf(b.queueArguments);
        this.bindings = List.copyOf(b.bindings);
        this.action = Objects.requireNonNull(b.action, "action");
        this.tenantId = blankToNull(b.tenantId);
        this.valueFormat = b.valueFormat;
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
        if (valueFormat == ValueFormat.TEXT) {
            allSources().stream().filter(ValueSource::requiresJson).findFirst().ifPresent(s -> {
                throw invalid(name, "source '%s' needs JSON, but valueFormat is TEXT".formatted(s));
            });
        }
        if (b.concurrency < 1) {
            throw invalid(name, "concurrency must be at least 1");
        }
        this.concurrency = b.concurrency;
        if (b.prefetch < 1) {
            throw invalid(name, "prefetch must be at least 1");
        }
        this.prefetch = b.prefetch;
        this.onPoison = b.onPoison;
        if (onPoison == PoisonHandling.DEAD_LETTER) {
            this.deadLetterExchange = b.deadLetterExchange == null ? "" : b.deadLetterExchange;
            this.deadLetterRoutingKey = b.deadLetterRoutingKey == null || b.deadLetterRoutingKey.isBlank()
                    ? queue + ".dlq"
                    : b.deadLetterRoutingKey;
        } else {
            this.deadLetterExchange = null;
            this.deadLetterRoutingKey = null;
        }
        if (b.maxAttempts < 1) {
            throw invalid(name, "maxAttempts must be at least 1");
        }
        this.maxAttempts = b.maxAttempts;
        this.initialBackoff = positive(b.initialBackoff, "initialBackoff");
        if (b.backoffMultiplier < 1.0) {
            throw invalid(name, "backoffMultiplier must be at least 1");
        }
        this.backoffMultiplier = b.backoffMultiplier;
        this.maxBackoff = positive(b.maxBackoff, "maxBackoff");
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw invalid(name, "maxBackoff must not be shorter than initialBackoff");
        }
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    private List<ValueSource> allSources() {
        List<ValueSource> all = new ArrayList<>(correlationKeys.values());
        all.addAll(variables.values());
        if (businessKey != null) {
            all.add(businessKey);
        }
        return all;
    }

    private Map<String, ValueSource> parseAll(Map<String, String> sources, String what) {
        Map<String, ValueSource> parsed = new LinkedHashMap<>();
        sources.forEach((key, expression) -> {
            requireText(key, what + " name");
            parsed.put(key, source(expression, what + " '" + key + "'"));
        });
        return Map.copyOf(parsed);
    }

    private ValueSource source(String expression, String what) {
        try {
            return ValueSource.parse(expression);
        } catch (IllegalArgumentException e) {
            throw invalid(name, what + ": " + e.getMessage());
        }
    }

    private Duration positive(Duration duration, String what) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw invalid(name, what + " must be positive");
        }
        return duration;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static String requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("AMQP subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("AMQP subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The broker name; {@code null} for the default broker. */
    public String broker() {
        return broker;
    }

    public String queue() {
        return queue;
    }

    public boolean declareQueue() {
        return declareQueue;
    }

    public Map<String, Object> queueArguments() {
        return queueArguments;
    }

    public List<Binding> bindings() {
        return bindings;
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
    public ValueSource businessKey() {
        return businessKey;
    }

    public Map<String, ValueSource> correlationKeys() {
        return correlationKeys;
    }

    public Map<String, ValueSource> variables() {
        return variables;
    }

    public ValueFormat valueFormat() {
        return valueFormat;
    }

    public int concurrency() {
        return concurrency;
    }

    public int prefetch() {
        return prefetch;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The dead-letter exchange ({@code ""} is the default exchange), {@code null} unless dead-lettering. */
    public String deadLetterExchange() {
        return deadLetterExchange;
    }

    /** The dead-letter routing key, {@code null} unless dead-lettering. */
    public String deadLetterRoutingKey() {
        return deadLetterRoutingKey;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public Duration initialBackoff() {
        return initialBackoff;
    }

    public double backoffMultiplier() {
        return backoffMultiplier;
    }

    public Duration maxBackoff() {
        return maxBackoff;
    }

    /** The pause before attempt {@code attempt + 1}, after {@code attempt} failed attempts (1-based). */
    public Duration backoffAfter(int attempt) {
        double millis = initialBackoff.toMillis() * Math.pow(backoffMultiplier, Math.max(0, attempt - 1));
        return millis >= maxBackoff.toMillis() ? maxBackoff : Duration.ofMillis((long) millis);
    }

    /**
     * Builder; not thread-safe. Defaults: JSON bodies, {@code payload} = whole body, concurrency 1, prefetch 10,
     * dead-letter poison handling to the default exchange with routing key {@code <queue>.dlq}, 5 attempts with a
     * back-off of 1 s, doubling, up to 30 s.
     */
    public static final class Builder {
        private final String name;
        private String broker;
        private String queue;
        private boolean declareQueue;
        private final Map<String, Object> queueArguments = new LinkedHashMap<>();
        private final List<Binding> bindings = new ArrayList<>();
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private ValueFormat valueFormat = ValueFormat.JSON;
        private int concurrency = 1;
        private int prefetch = 10;
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        private String deadLetterExchange;
        private String deadLetterRoutingKey;
        private int maxAttempts = 5;
        private Duration initialBackoff = Duration.ofSeconds(1);
        private double backoffMultiplier = 2.0;
        private Duration maxBackoff = Duration.ofSeconds(30);

        private Builder(String name) {
            this.name = name;
        }

        /** The broker to consume from; default: the default broker. */
        public Builder broker(String broker) {
            this.broker = broker;
            return this;
        }

        /** The queue to consume. */
        public Builder queue(String queue) {
            this.queue = queue;
            return this;
        }

        /** Declare the queue (durable, not exclusive, not auto-delete) when the subscription starts. */
        public Builder declareQueue(boolean declareQueue) {
            this.declareQueue = declareQueue;
            return this;
        }

        /** An argument of the declared queue, for example {@code x-dead-letter-exchange} or {@code x-queue-type}. */
        public Builder queueArgument(String name, Object value) {
            this.queueArguments.put(name, value);
            return this;
        }

        public Builder queueArguments(Map<String, ?> arguments) {
            this.queueArguments.putAll(arguments);
            return this;
        }

        /** Bind the queue to an exchange; declare the exchange when {@code exchangeType} is given. */
        public Builder bind(String exchange, String routingKey, String exchangeType) {
            this.bindings.add(new Binding(exchange, routingKey, exchangeType));
            return this;
        }

        public Builder bindings(List<Binding> bindings) {
            this.bindings.addAll(bindings);
            return this;
        }

        /** Start a process instance of this definition key for every delivery. */
        public Builder startProcess(String processDefinitionKey) {
            this.action = InboundAction.START_PROCESS;
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate the Operaton message of this name for every delivery. */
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

        public Builder valueFormat(ValueFormat valueFormat) {
            this.valueFormat = Objects.requireNonNull(valueFormat, "valueFormat");
            return this;
        }

        /** Number of consumer channels, each with its own consumer thread of the broker's callback pool. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        /** Unacknowledged messages the broker sends to one consumer channel ahead of processing. */
        public Builder prefetch(int prefetch) {
            this.prefetch = prefetch;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** Dead-letter exchange; default the default exchange ({@code ""}). */
        public Builder deadLetterExchange(String deadLetterExchange) {
            this.deadLetterExchange = deadLetterExchange;
            return this;
        }

        /** Dead-letter routing key; default {@code <queue>.dlq}. */
        public Builder deadLetterRoutingKey(String deadLetterRoutingKey) {
            this.deadLetterRoutingKey = deadLetterRoutingKey;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder initialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
            return this;
        }

        public Builder backoffMultiplier(double backoffMultiplier) {
            this.backoffMultiplier = backoffMultiplier;
            return this;
        }

        public Builder maxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the subscription is invalid
         */
        public AmqpSubscription build() {
            return new AmqpSubscription(this);
        }
    }
}
