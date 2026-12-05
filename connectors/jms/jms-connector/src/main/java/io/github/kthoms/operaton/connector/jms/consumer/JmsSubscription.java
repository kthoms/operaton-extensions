/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms.consumer;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound subscription: which queue or topic is consumed and what each message does in the engine. Immutable and
 * validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once in a transacted JMS session. A message is acknowledged (the session committed) only
 * after the engine call succeeded, or the message was dead-lettered, which happens in the same transaction. An
 * engine failure (no matching process for a message, an exception in the process, optimistic locking) is retried in
 * place, with exponential back-off between the attempts ({@code initialBackoff}, multiplied by
 * {@code backoffMultiplier}, capped at {@code maxBackoff}), up to {@code maxAttempts}; then the message is poison. A
 * message that cannot be decoded or mapped is poison at once.
 *
 * <p>Destination: a queue is consumed by {@code concurrency} competing consumers. A topic is consumed through a
 * <em>shared</em> subscription named {@code subscriptionName} (JMS 2.0): durable by default, so the broker keeps the
 * messages while the engine is down, and shared by the {@code concurrency} consumers (and by every engine node that
 * uses the same name), so each message is processed once per subscription name. JMS has no way to declare queues
 * or topics: they exist as the broker's auto-creation policy or an administrator makes them.
 */
public final class JmsSubscription {

    /** Default {@link #maxBodyBytes()}: 10 MiB. */
    public static final long DEFAULT_MAX_BODY_BYTES = 10L * 1024 * 1024;

    private final String name;
    private final String broker;
    private final String destination;
    private final DestinationType destinationType;
    private final String subscriptionName;
    private final boolean durable;
    private final String selector;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final ValueSource businessKey;
    private final Map<String, ValueSource> correlationKeys;
    private final Map<String, ValueSource> variables;
    private final ValueFormat valueFormat;
    private final int concurrency;
    private final PoisonHandling onPoison;
    private final String deadLetterQueue;
    private final int maxAttempts;
    private final long maxBodyBytes;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    private JmsSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.broker = blankToNull(b.broker);
        if (b.destination == null || b.destination.isBlank()) {
            throw invalid(name, "destination is required");
        }
        this.destination = b.destination;
        this.destinationType = Objects.requireNonNull(b.destinationType, "destinationType");
        this.subscriptionName = blankToNull(b.subscriptionName);
        if (destinationType == DestinationType.TOPIC && subscriptionName == null) {
            throw invalid(name, "a TOPIC needs a subscriptionName (the name of the shared subscription)");
        }
        if (destinationType == DestinationType.QUEUE && subscriptionName != null) {
            throw invalid(name, "subscriptionName only applies to a TOPIC");
        }
        this.durable = b.durable;
        this.selector = blankToNull(b.selector);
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
        this.onPoison = b.onPoison;
        if (onPoison == PoisonHandling.DEAD_LETTER) {
            this.deadLetterQueue =
                    b.deadLetterQueue == null || b.deadLetterQueue.isBlank() ? destination + ".dlq" : b.deadLetterQueue;
        } else {
            if (b.deadLetterQueue != null && !b.deadLetterQueue.isBlank()) {
                throw invalid(name, "deadLetterQueue only applies with onPoison DEAD_LETTER");
            }
            this.deadLetterQueue = null;
        }
        if (b.maxAttempts < 1) {
            throw invalid(name, "maxAttempts must be at least 1");
        }
        this.maxAttempts = b.maxAttempts;
        if (b.maxBodyBytes < 1) {
            throw invalid(name, "maxBodyBytes must be at least 1");
        }
        this.maxBodyBytes = b.maxBodyBytes;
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
            throw new IllegalArgumentException("JMS subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("JMS subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The broker name; {@code null} for the default broker. */
    public String broker() {
        return broker;
    }

    public String destination() {
        return destination;
    }

    public DestinationType destinationType() {
        return destinationType;
    }

    /** The name of the shared topic subscription, {@code null} for a queue. */
    public String subscriptionName() {
        return subscriptionName;
    }

    /** Whether the topic subscription is durable (survives the consumers); meaningful for a topic only. */
    public boolean durable() {
        return durable;
    }

    /** The JMS message selector, {@code null} when none. */
    public String selector() {
        return selector;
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

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The dead-letter queue, {@code null} unless dead-lettering. */
    public String deadLetterQueue() {
        return deadLetterQueue;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /** Largest body accepted; a larger message is poison and is not read into memory. */
    public long maxBodyBytes() {
        return maxBodyBytes;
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
     * Builder; not thread-safe. Defaults: JSON bodies, {@code payload} = whole body, concurrency 1, durable topic
     * subscriptions, dead-letter poison handling to the queue {@code <destination>.dlq}, 5 attempts with a back-off of
     * 1 s, doubling, up to 30 s.
     */
    public static final class Builder {
        private final String name;
        private String broker;
        private String destination;
        private DestinationType destinationType = DestinationType.QUEUE;
        private String subscriptionName;
        private boolean durable = true;
        private String selector;
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private ValueFormat valueFormat = ValueFormat.JSON;
        private int concurrency = 1;
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        private String deadLetterQueue;
        private int maxAttempts = 5;
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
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

        /** Consume this queue. */
        public Builder queue(String queue) {
            this.destination = queue;
            this.destinationType = DestinationType.QUEUE;
            return this;
        }

        /**
         * Consume this topic through the shared subscription {@code subscriptionName}.
         *
         * @param topic the topic name
         * @param subscriptionName the name of the shared subscription (also the durable subscription's name)
         */
        public Builder topic(String topic, String subscriptionName) {
            this.destination = topic;
            this.destinationType = DestinationType.TOPIC;
            this.subscriptionName = subscriptionName;
            return this;
        }

        public Builder destination(String destination) {
            this.destination = destination;
            return this;
        }

        public Builder destinationType(DestinationType destinationType) {
            this.destinationType = Objects.requireNonNull(destinationType, "destinationType");
            return this;
        }

        public Builder subscriptionName(String subscriptionName) {
            this.subscriptionName = subscriptionName;
            return this;
        }

        /** Whether a topic subscription is durable (default) or only lives while the consumers are connected. */
        public Builder durable(boolean durable) {
            this.durable = durable;
            return this;
        }

        /** A JMS message selector (SQL92 subset over headers and properties); default: every message. */
        public Builder selector(String selector) {
            this.selector = selector;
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

        /** Number of consumers, each with its own session and thread. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** Dead-letter queue; default {@code <destination>.dlq}. */
        public Builder deadLetterQueue(String deadLetterQueue) {
            this.deadLetterQueue = deadLetterQueue;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        /** Largest body accepted, default 10 MiB; a larger message is poison. */
        public Builder maxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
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
        public JmsSubscription build() {
            return new JmsSubscription(this);
        }
    }
}
