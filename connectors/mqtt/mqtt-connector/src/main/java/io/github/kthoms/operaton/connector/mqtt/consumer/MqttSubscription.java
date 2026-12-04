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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound subscription: which topic filter is consumed and what each message does in the engine. Immutable and
 * validated on construction ({@link #builder(String)}): an invalid subscription never starts.
 *
 * <p>Delivery is at-least-once. A QoS 1 or 2 message is acknowledged to the broker (PUBACK, PUBREC) only after the
 * engine call succeeded, or the message was dead-lettered. An engine failure (no matching process for a message, an
 * exception in the process, optimistic locking) is retried in place, with exponential back-off between the attempts
 * ({@code initialBackoff}, multiplied by {@code backoffMultiplier}, capped at {@code maxBackoff}), up to
 * {@code maxAttempts}; then the message is poison. A message that cannot be decoded or mapped is poison at once.
 * A QoS 0 message has no acknowledgement: the broker does not redeliver it, so it is lost when the engine is down,
 * and it is retried in place only while the consumer is running.
 *
 * <p>The messages of one subscription are processed one at a time, in the order the broker delivered them (MQTT
 * requires acknowledgements in that order). The subscription connects as {@code <clientIdPrefix>-<name>} with a
 * persistent session unless {@code cleanStart} is set, so the broker keeps QoS 1 and 2 messages while the engine is
 * down and delivers them when it reconnects; the client identifier must be unique on the broker, which a filter of the
 * form {@code $share/<group>/<filter>} (MQTT 5 shared subscription) combines with several engine nodes.
 */
public final class MqttSubscription {

    /** Default {@link #maxBodyBytes()}: 10 MiB. */
    public static final long DEFAULT_MAX_BODY_BYTES = 10L * 1024 * 1024;

    /** Default {@link #prefetch()}. */
    public static final int DEFAULT_PREFETCH = 100;

    private final String name;
    private final String broker;
    private final String topicFilter;
    private final QosLevel qos;
    private final boolean cleanStart;
    private final InboundAction action;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final ValueSource businessKey;
    private final Map<String, ValueSource> correlationKeys;
    private final Map<String, ValueSource> variables;
    private final ValueFormat valueFormat;
    private final RetainedHandling retainedMessages;
    private final PoisonHandling onPoison;
    private final String deadLetterTopic;
    private final int maxAttempts;
    private final long maxBodyBytes;
    private final int prefetch;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    private MqttSubscription(Builder b) {
        this.name = requireText(b.name, "name");
        this.broker = blankToNull(b.broker);
        if (b.topicFilter == null || b.topicFilter.isBlank()) {
            throw invalid(name, "topicFilter is required");
        }
        this.topicFilter = validFilter(name, b.topicFilter);
        this.qos = Objects.requireNonNull(b.qos, "qos");
        this.cleanStart = b.cleanStart;
        if (b.action == null) {
            throw invalid(name, "action is required: START_PROCESS or CORRELATE_MESSAGE");
        }
        this.action = b.action;
        this.tenantId = blankToNull(b.tenantId);
        this.valueFormat = b.valueFormat;
        this.retainedMessages = Objects.requireNonNull(b.retainedMessages, "retainedMessages");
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
        this.onPoison = Objects.requireNonNull(b.onPoison, "onPoison");
        if (onPoison == PoisonHandling.DEAD_LETTER) {
            String topic =
                    b.deadLetterTopic == null || b.deadLetterTopic.isBlank() ? "deadletter/" + name : b.deadLetterTopic;
            try {
                this.deadLetterTopic = OutboundMessage.validTopic("deadLetterTopic", topic);
            } catch (IllegalArgumentException e) {
                throw invalid(name, e.getMessage());
            }
            if (TopicFilters.matches(topicFilter, this.deadLetterTopic)) {
                throw invalid(
                        name,
                        "deadLetterTopic '%s' must differ from the subscribed topic filter '%s' and not be matched by it: the subscription would consume its own dead letters in an endless loop; choose a dead-letter topic outside the filter"
                                .formatted(this.deadLetterTopic, topicFilter));
            }
        } else {
            if (b.deadLetterTopic != null && !b.deadLetterTopic.isBlank()) {
                throw invalid(name, "deadLetterTopic only applies with onPoison DEAD_LETTER");
            }
            this.deadLetterTopic = null;
        }
        if (b.maxAttempts < 1) {
            throw invalid(name, "maxAttempts must be at least 1");
        }
        this.maxAttempts = b.maxAttempts;
        if (b.maxBodyBytes < 1) {
            throw invalid(name, "maxBodyBytes must be at least 1");
        }
        this.maxBodyBytes = b.maxBodyBytes;
        if (b.prefetch < 1) {
            throw invalid(name, "prefetch must be at least 1");
        }
        this.prefetch = b.prefetch;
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

    /**
     * Checks a topic filter: levels separated by {@code /}, {@code +} as a whole level, {@code #} as the last level; an
     * optional {@code $share/<group>/} prefix.
     */
    private static String validFilter(String name, String filter) {
        String rest = filter;
        if (rest.startsWith("$share/")) {
            int end = rest.indexOf('/', "$share/".length());
            String group = end < 0 ? "" : rest.substring("$share/".length(), end);
            if (group.isEmpty() || group.contains("+") || group.contains("#")) {
                throw invalid(
                        name,
                        "'%s' is not a valid shared subscription: expected $share/<group>/<filter>".formatted(filter));
            }
            rest = rest.substring(end + 1);
            if (rest.isEmpty()) {
                throw invalid(name, "'%s' has no topic filter after the group".formatted(filter));
            }
        }
        if (rest.indexOf('\u0000') >= 0) {
            throw invalid(name, "the topic filter contains a NUL character");
        }
        if (filter.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65535) {
            throw invalid(name, "the topic filter is longer than 65535 bytes");
        }
        String[] levels = rest.split("/", -1);
        for (int i = 0; i < levels.length; i++) {
            String level = levels[i];
            if (level.contains("#") && (!level.equals("#") || i != levels.length - 1)) {
                throw invalid(name, "'%s': # must be the last level, on its own".formatted(filter));
            }
            if (level.contains("+") && !level.equals("+")) {
                throw invalid(name, "'%s': + must be a whole level".formatted(filter));
            }
        }
        return filter;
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
            throw new IllegalArgumentException("MQTT subscription: " + what + " must not be blank");
        }
        return text;
    }

    private static IllegalArgumentException invalid(String name, String reason) {
        return new IllegalArgumentException("MQTT subscription '%s': %s".formatted(name, reason));
    }

    public String name() {
        return name;
    }

    /** The broker name; {@code null} for the default broker. */
    public String broker() {
        return broker;
    }

    public String topicFilter() {
        return topicFilter;
    }

    public QosLevel qos() {
        return qos;
    }

    /** Whether the broker's session of this subscription is discarded at every connect. */
    public boolean cleanStart() {
        return cleanStart;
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

    public RetainedHandling retainedMessages() {
        return retainedMessages;
    }

    public PoisonHandling onPoison() {
        return onPoison;
    }

    /** The dead-letter topic, {@code null} unless dead-lettering. */
    public String deadLetterTopic() {
        return deadLetterTopic;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /**
     * Largest payload accepted. With MQTT 5 it is sent to the broker as the maximum packet size (plus room for the
     * headers), so a larger message is never delivered; with MQTT 3.1.1 a larger message is poison after receipt.
     */
    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    /** How many received messages wait for the worker before the client stops reading further ones. */
    public int prefetch() {
        return prefetch;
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
     * Builder; not thread-safe. Defaults: QoS 1, persistent session, JSON bodies, {@code payload} = whole body,
     * retained messages ignored, dead-letter poison handling to the topic {@code deadletter/<name>}, 5 attempts with a
     * back-off of 1 s, doubling, up to 30 s.
     */
    public static final class Builder {
        private final String name;
        private String broker;
        private String topicFilter;
        private QosLevel qos = QosLevel.AT_LEAST_ONCE;
        private boolean cleanStart;
        private InboundAction action;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private ValueFormat valueFormat = ValueFormat.JSON;
        private RetainedHandling retainedMessages = RetainedHandling.IGNORE;
        private PoisonHandling onPoison = PoisonHandling.DEAD_LETTER;
        private String deadLetterTopic;
        private int maxAttempts = 5;
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
        private int prefetch = DEFAULT_PREFETCH;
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

        /** The topic filter, with {@code +} and {@code #} wildcards; {@code $share/<group>/<filter>} for MQTT 5. */
        public Builder topicFilter(String topicFilter) {
            this.topicFilter = topicFilter;
            return this;
        }

        /** The QoS the subscription asks for (the broker may grant less); default 1. */
        public Builder qos(QosLevel qos) {
            this.qos = Objects.requireNonNull(qos, "qos");
            return this;
        }

        /** {@code true} discards the broker's session at every connect: no message is kept while the engine is down. */
        public Builder cleanStart(boolean cleanStart) {
            this.cleanStart = cleanStart;
            return this;
        }

        /** Start a process instance of this definition key for every message. */
        public Builder startProcess(String processDefinitionKey) {
            this.action = InboundAction.START_PROCESS;
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate the Operaton message of this name for every message. */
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

        public Builder retainedMessages(RetainedHandling retainedMessages) {
            this.retainedMessages = Objects.requireNonNull(retainedMessages, "retainedMessages");
            return this;
        }

        public Builder onPoison(PoisonHandling onPoison) {
            this.onPoison = Objects.requireNonNull(onPoison, "onPoison");
            return this;
        }

        /** Dead-letter topic; default {@code deadletter/<name>}. */
        public Builder deadLetterTopic(String deadLetterTopic) {
            this.deadLetterTopic = deadLetterTopic;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        /** Largest payload accepted, default 10 MiB; see {@link MqttSubscription#maxBodyBytes()}. */
        public Builder maxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
            return this;
        }

        /** How many received messages may wait for the worker, default 100. */
        public Builder prefetch(int prefetch) {
            this.prefetch = prefetch;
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
        public MqttSubscription build() {
            return new MqttSubscription(this);
        }
    }
}
