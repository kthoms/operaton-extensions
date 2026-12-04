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
package io.github.kthoms.operaton.connector.nats.consumer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One inbound subscription: which JetStream durable consumer is read and what each message does in the engine.
 * Immutable and validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Only JetStream is consumed. A core NATS subscription is at-most-once (a message that arrives while the engine
 * is down, or while the engine call fails, is gone), which cannot give the guarantee below, so it is not offered; a
 * stream with a durable consumer keeps the messages while the engine is down.
 *
 * <p>Delivery is at-least-once with explicit acknowledgements. A message is acknowledged only after the engine call
 * succeeded, or after it was dead-lettered. An engine failure (no matching process for a message, an exception in the
 * process, optimistic locking) is retried in place with exponential back-off between the attempts
 * ({@code initialBackoff}, multiplied by {@code backoffMultiplier}, capped at {@code maxBackoff}), up to
 * {@code maxAttempts}; then the message is poison. While a message is processed the consumer extends its
 * acknowledgement deadline ({@code ackWait}) in the background. A message that cannot be decoded or mapped is poison
 * at once.
 *
 * <p>The durable consumer is created (or its updatable settings are updated) when the subscription starts, in the
 * existing stream; the stream must exist. With {@code bind} the consumer must exist and is used as it is. The
 * {@code concurrency} workers pull from the same durable consumer, as does every engine node that uses the same
 * durable name: each message is processed once per durable name.
 */
public final class NatsSubscription {

    /** Default {@link #maxBodyBytes()}: 10 MiB. */
    public static final long DEFAULT_MAX_BODY_BYTES = 10L * 1024 * 1024;

    /** Default {@link #ackWait()}. */
    public static final Duration DEFAULT_ACK_WAIT = Duration.ofSeconds(30);

    private static final Pattern STREAM_OR_DURABLE = Pattern.compile("[A-Za-z0-9_-]+");

    private final String name;
    private final String server;
    private final String stream;
    private final String durable;
    private final String filterSubject;
    private final boolean bind;
    private final DeliverFrom deliverFrom;
    private final Duration ackWait;
    private final long maxDeliver;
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
    private final String deadLetterSubject;
    private final int maxAttempts;
    private final long maxBodyBytes;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    private NatsSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.server = blankToNull(b.server);
        this.stream = token(b.stream, "stream");
        this.durable = token(b.durable, "durable");
        this.bind = b.bind;
        this.filterSubject = blankToNull(b.filterSubject);
        if (bind && filterSubject != null) {
            throw invalid(name, "filterSubject does not apply with bind (the existing consumer's filter is used)");
        }
        if (!bind) {
            if (filterSubject == null) {
                throw invalid(name, "filterSubject is required (or bind an existing consumer)");
            }
            checkFilter(filterSubject);
        }
        this.deliverFrom = Objects.requireNonNull(b.deliverFrom, "deliverFrom");
        if (bind && b.deliverFrom != DeliverFrom.ALL) {
            throw invalid(name, "deliverFrom does not apply with bind");
        }
        this.ackWait = positive(b.ackWait, "ackWait");
        if (ackWait.toMillis() < 3) {
            throw invalid(name, "ackWait must be at least 3 ms");
        }
        if (b.maxDeliver == 0 || b.maxDeliver < -1) {
            throw invalid(name, "maxDeliver must be -1 (unlimited) or positive");
        }
        this.maxDeliver = b.maxDeliver;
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
        this.onPoison = Objects.requireNonNull(b.onPoison, "onPoison");
        String dlq = blankToNull(b.deadLetterSubject);
        if (onPoison == PoisonHandling.DEAD_LETTER) {
            if (dlq == null) {
                throw invalid(
                        name,
                        "onPoison DEAD_LETTER needs a deadLetterSubject that a stream stores (or choose TERMINATE or REJECT)");
            }
            this.deadLetterSubject = dlq;
            checkPublishSubject(dlq);
            if (filterSubject != null && matches(filterSubject, dlq)) {
                throw invalid(
                        name,
                        "the filterSubject '%s' matches the deadLetterSubject '%s': a dead letter would be consumed again"
                                .formatted(filterSubject, dlq));
            }
        } else {
            if (dlq != null) {
                throw invalid(name, "deadLetterSubject only applies with onPoison DEAD_LETTER");
            }
            this.deadLetterSubject = null;
        }
        if (b.maxAttempts < 1) {
            throw invalid(name, "maxAttempts must be at least 1");
        }
        this.maxAttempts = b.maxAttempts;
        // the poison decision of an unexpected error is made from the server's delivery count: a consumer that stops
        // redelivering earlier strands the message (neither acknowledged nor dead-lettered). With REJECT the
        // consumer's own limit is the intended end, and a bound consumer's limit is not ours to set.
        if (!bind && onPoison != PoisonHandling.REJECT && b.maxDeliver != -1 && b.maxDeliver < b.maxAttempts) {
            throw invalid(
                    name,
                    "maxDeliver (%d) must be -1 (unlimited) or at least maxAttempts (%d): the server would stop redelivering before the message is judged poison"
                            .formatted(b.maxDeliver, b.maxAttempts));
        }
        if (b.maxBodyBytes < 1) {
            throw invalid(name, "maxBodyBytes must be at least 1");
        }
        this.maxBodyBytes = b.maxBodyBytes;
        this.initialBackoff = positive(b.initialBackoff, "initialBackoff");
        if (!(b.backoffMultiplier >= 1.0) || Double.isInfinite(b.backoffMultiplier)) {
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

    private void checkFilter(String filter) {
        String[] tokens = filter.split("\\.", -1);
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.isEmpty() || token.chars().anyMatch(Character::isWhitespace)) {
                throw invalid(name, "filterSubject '%s' is not a valid subject filter".formatted(filter));
            }
            if (token.equals(">") && i != tokens.length - 1) {
                throw invalid(name, "filterSubject '%s': '>' is only allowed as the last token".formatted(filter));
            }
            if (token.contains("*") && !token.equals("*") || token.contains(">") && !token.equals(">")) {
                throw invalid(name, "filterSubject '%s': wildcards must be whole tokens".formatted(filter));
            }
        }
    }

    /**
     * Whether a subject filter ({@code *} one token, {@code >} one or more trailing tokens) matches a concrete
     * subject.
     */
    public static boolean matches(String filter, String subject) {
        String[] f = filter.split("\\.", -1);
        String[] s = subject.split("\\.", -1);
        for (int i = 0; i < f.length; i++) {
            if (f[i].equals(">")) {
                return i < s.length;
            }
            if (i >= s.length || !(f[i].equals("*") || f[i].equals(s[i]))) {
                return false;
            }
        }
        return f.length == s.length;
    }

    private void checkPublishSubject(String subject) {
        try {
            io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage.checkSubject(subject);
        } catch (IllegalArgumentException e) {
            throw invalid(name, "deadLetterSubject: " + e.getMessage());
        }
    }

    private String token(String text, String what) {
        if (text == null || text.isBlank()) {
            throw invalid(name, what + " is required");
        }
        if (!STREAM_OR_DURABLE.matcher(text).matches()) {
            throw invalid(name, "%s '%s' is not valid (letters, digits, '_' and '-')".formatted(what, text));
        }
        return text;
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
            throw new IllegalArgumentException("NATS subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("NATS subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The server name; {@code null} for the default server. */
    public String server() {
        return server;
    }

    public String stream() {
        return stream;
    }

    /** The durable consumer name. */
    public String durable() {
        return durable;
    }

    /** The subject filter of the consumer, {@code null} with {@link #bind()}. */
    public String filterSubject() {
        return filterSubject;
    }

    /** Whether the durable consumer must exist and is used as it is. */
    public boolean bind() {
        return bind;
    }

    public DeliverFrom deliverFrom() {
        return deliverFrom;
    }

    /** How long the server waits for an acknowledgement before it redelivers; extended while a message is processed. */
    public Duration ackWait() {
        return ackWait;
    }

    /** The consumer's delivery limit, -1 for unlimited. */
    public long maxDeliver() {
        return maxDeliver;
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

    /** The dead-letter subject, {@code null} unless dead-lettering. */
    public String deadLetterSubject() {
        return deadLetterSubject;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /** Largest body accepted; a larger message is poison. */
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
     * Builder; not thread-safe. Defaults: JSON bodies, {@code payload} = whole body, concurrency 1, consumer from
     * the start of the stream, ack wait 30 s, unlimited deliveries, dead-letter poison handling (needs a
     * {@code deadLetterSubject}), 5 attempts with a back-off of 1 s, doubling, up to 30 s.
     */
    public static final class Builder {
        private final String name;
        private String server;
        private String stream;
        private String durable;
        private String filterSubject;
        private boolean bind;
        private DeliverFrom deliverFrom = DeliverFrom.ALL;
        private Duration ackWait = DEFAULT_ACK_WAIT;
        private long maxDeliver = -1;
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
        private String deadLetterSubject;
        private int maxAttempts = 5;
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
        private Duration initialBackoff = Duration.ofSeconds(1);
        private double backoffMultiplier = 2.0;
        private Duration maxBackoff = Duration.ofSeconds(30);

        private Builder(String name) {
            this.name = name;
        }

        /** The server to consume from; default: the default server. */
        public Builder server(String server) {
            this.server = server;
            return this;
        }

        /** The stream that holds the messages; it must exist. */
        public Builder stream(String stream) {
            this.stream = stream;
            return this;
        }

        /** Name of the durable consumer, created in the stream if it does not exist. */
        public Builder durable(String durable) {
            this.durable = durable;
            return this;
        }

        /** Subject filter of the consumer (wildcards {@code *} and {@code >} allowed). */
        public Builder filterSubject(String filterSubject) {
            this.filterSubject = filterSubject;
            return this;
        }

        /** Use the existing durable consumer as it is instead of creating or updating it. */
        public Builder bind(boolean bind) {
            this.bind = bind;
            return this;
        }

        public Builder deliverFrom(DeliverFrom deliverFrom) {
            this.deliverFrom = Objects.requireNonNull(deliverFrom, "deliverFrom");
            return this;
        }

        public Builder ackWait(Duration ackWait) {
            this.ackWait = ackWait;
            return this;
        }

        /** The consumer's delivery limit, -1 (default) for unlimited. */
        public Builder maxDeliver(long maxDeliver) {
            this.maxDeliver = maxDeliver;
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

        /** Number of workers pulling from the consumer, each with its own thread. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** The subject poison messages are published to; a stream must store it. */
        public Builder deadLetterSubject(String deadLetterSubject) {
            this.deadLetterSubject = deadLetterSubject;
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
        public NatsSubscription build() {
            return new NatsSubscription(this);
        }
    }
}
