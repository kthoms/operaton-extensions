/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound subscription: which stream is read through which consumer group and what each entry does in the
 * engine. Immutable and validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once. An entry is acknowledged ({@code XACK}) only after the engine call succeeded (or the
 * entry was dead-lettered or skipped as poison). An engine failure (no matching process for a message, an exception
 * in the process, optimistic locking) is retried in place, with exponential back-off between the attempts
 * ({@code initialBackoff}, multiplied by {@code backoffMultiplier}, capped at {@code maxBackoff}), up to
 * {@code maxAttempts}; then the entry is poison. An entry that cannot be mapped is poison at once.
 *
 * <p>Entries that were delivered to a consumer that died stay in the group's pending list; every consumer claims the
 * entries that are idle for {@code claimIdle} ({@code XAUTOCLAIM}) and processes them, so a crash costs a delay, not
 * the entry. Each consumer takes its idle clock back to zero before every attempt on an entry, so the clock of an
 * entry that waits in a batch does not run; {@code claimIdle} must be longer than the worst-case time of one entry
 * including its retries; the constructor rejects a value that is not. {@code claimIdle} is required (not zero): the
 * consumer names are random per start, so an entry left pending (a failed dead-letter append, a stop in the middle of
 * a batch) is only ever read again by a claim.
 *
 * <p>The consumer group is created when the subscription starts ({@code createGroup}, with the stream, starting at
 * {@code groupStartId}: {@code 0} = the whole stream, {@code $} = only entries added from now on).
 */
public final class StreamSubscription {

    private final String name;
    private final String connection;
    private final String stream;
    private final String group;
    private final boolean createGroup;
    private final String groupStartId;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final ValueSource businessKey;
    private final Map<String, ValueSource> correlationKeys;
    private final Map<String, ValueSource> variables;
    private final int concurrency;
    private final int batchSize;
    private final Duration pollTimeout;
    private final Duration claimIdle;
    private final PoisonHandling onPoison;
    private final String deadLetterStream;
    private final int maxAttempts;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    private StreamSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.connection = blankToNull(b.connection);
        if (b.stream == null || b.stream.isBlank()) {
            throw invalid(name, "stream is required");
        }
        this.stream = b.stream;
        this.group = b.group == null || b.group.isBlank() ? "operaton-" + name : b.group;
        this.createGroup = b.createGroup;
        if (b.groupStartId == null || !b.groupStartId.matches("\\$|0|\\d+(-\\d+)?")) {
            throw invalid(name, "groupStartId must be 0, $ or a stream id, got '" + b.groupStartId + "'");
        }
        this.groupStartId = b.groupStartId;
        this.action = Objects.requireNonNull(b.action, "action");
        this.tenantId = blankToNull(b.tenantId);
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
        Map<String, String> variableSources = b.variables.isEmpty() ? Map.of("payload", "fields") : b.variables;
        this.variables = parseAll(variableSources, "variable");
        if (b.concurrency < 1) {
            throw invalid(name, "concurrency must be at least 1");
        }
        this.concurrency = b.concurrency;
        if (b.batchSize < 1) {
            throw invalid(name, "batchSize must be at least 1");
        }
        this.batchSize = b.batchSize;
        this.pollTimeout = positive(b.pollTimeout, "pollTimeout");
        this.onPoison = Objects.requireNonNull(b.onPoison, "onPoison");
        if (onPoison == PoisonHandling.DEAD_LETTER) {
            this.deadLetterStream =
                    b.deadLetterStream == null || b.deadLetterStream.isBlank() ? stream + ".dlq" : b.deadLetterStream;
            if (deadLetterStream.equals(stream)) {
                throw invalid(name, "deadLetterStream must differ from the stream");
            }
        } else {
            this.deadLetterStream = null;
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
        if (b.claimIdle == null || b.claimIdle.isZero() || b.claimIdle.isNegative()) {
            throw invalid(
                    name,
                    "claimIdle must be positive: consumer names are random per start, so an entry that stays pending (a failed dead-letter append, a stop in the middle of a batch) is only read again by a claim");
        }
        this.claimIdle = b.claimIdle;
        if (claimIdle.compareTo(worstCaseHandling()) <= 0) {
            throw invalid(
                    name,
                    "claimIdle (%s) must be longer than the worst-case handling time of an entry, the sum of its retry back-offs (%s): a slower entry would be claimed by another consumer and handled twice"
                            .formatted(claimIdle, worstCaseHandling()));
        }
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** The sum of the pauses between all attempts of one entry. */
    private Duration worstCaseHandling() {
        Duration total = Duration.ZERO;
        for (int attempt = 1; attempt < maxAttempts; attempt++) {
            total = total.plus(backoffAfter(attempt));
        }
        return total;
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
            throw new IllegalArgumentException("Redis subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("Redis subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The connection name; {@code null} for the default connection. */
    public String connection() {
        return connection;
    }

    public String stream() {
        return stream;
    }

    /** The consumer group; default {@code operaton-<name>}. */
    public String group() {
        return group;
    }

    public boolean createGroup() {
        return createGroup;
    }

    public String groupStartId() {
        return groupStartId;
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

    public int concurrency() {
        return concurrency;
    }

    public int batchSize() {
        return batchSize;
    }

    /** How long one read blocks waiting for entries; also the reaction time of a stop. */
    public Duration pollTimeout() {
        return pollTimeout;
    }

    /** Pending entries idle this long are claimed from other consumers; always positive. */
    public Duration claimIdle() {
        return claimIdle;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The dead-letter stream, {@code null} unless dead-lettering. */
    public String deadLetterStream() {
        return deadLetterStream;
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
     * Builder; not thread-safe. Defaults: consumer group {@code operaton-<name>} created from the start of the
     * stream, {@code payload} = all fields as JSON, concurrency 1, batch 10, poll 1 s, claim after 60 s,
     * dead-letter poison handling to {@code <stream>.dlq}, 5 attempts with a back-off of 1 s, doubling, up to 30 s.
     */
    public static final class Builder {
        private final String name;
        private String connection;
        private String stream;
        private String group;
        private boolean createGroup = true;
        private String groupStartId = "0";
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private int concurrency = 1;
        private int batchSize = 10;
        private Duration pollTimeout = Duration.ofSeconds(1);
        private Duration claimIdle = Duration.ofSeconds(60);
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        private String deadLetterStream;
        private int maxAttempts = 5;
        private Duration initialBackoff = Duration.ofSeconds(1);
        private double backoffMultiplier = 2.0;
        private Duration maxBackoff = Duration.ofSeconds(30);

        private Builder(String name) {
            this.name = name;
        }

        /** The connection to read from; default: the default connection. */
        public Builder connection(String connection) {
            this.connection = connection;
            return this;
        }

        /** The stream to read. */
        public Builder stream(String stream) {
            this.stream = stream;
            return this;
        }

        /** The consumer group; default {@code operaton-<name>}. */
        public Builder group(String group) {
            this.group = group;
            return this;
        }

        /** Create the group (and the stream) when the subscription starts; default true. */
        public Builder createGroup(boolean createGroup) {
            this.createGroup = createGroup;
            return this;
        }

        /** Where a newly created group starts: {@code 0} (default, the whole stream), {@code $} or an entry id. */
        public Builder groupStartId(String groupStartId) {
            this.groupStartId = groupStartId;
            return this;
        }

        /** Start a process instance of this definition key for every entry. */
        public Builder startProcess(String processDefinitionKey) {
            this.action = InboundAction.START_PROCESS;
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate the Operaton message of this name for every entry. */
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

        /** A process variable to set from a source. Without any, {@code payload} is set to all fields as JSON. */
        public Builder variable(String variable, String source) {
            this.variables.put(variable, source);
            return this;
        }

        public Builder variables(Map<String, String> sources) {
            this.variables.putAll(sources);
            return this;
        }

        /** Number of consumer threads, each its own consumer of the group with its own connection. */
        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        /** Entries read per request. */
        public Builder batchSize(int batchSize) {
            this.batchSize = batchSize;
            return this;
        }

        public Builder pollTimeout(Duration pollTimeout) {
            this.pollTimeout = pollTimeout;
            return this;
        }

        /** Claim pending entries of other consumers after this idle time; must be positive. */
        public Builder claimIdle(Duration claimIdle) {
            this.claimIdle = claimIdle;
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** Dead-letter stream; default {@code <stream>.dlq}. */
        public Builder deadLetterStream(String deadLetterStream) {
            this.deadLetterStream = deadLetterStream;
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
        public StreamSubscription build() {
            return new StreamSubscription(this);
        }
    }
}
