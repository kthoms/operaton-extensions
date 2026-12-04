/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What to do with the events of one type (and optionally subject): start a process or correlate a message. Immutable
 * and validated on construction ({@link #builder(String)}): an invalid route never goes live.
 *
 * <p>A route matches an event when the event's {@code type} matches {@link #type()} and, when the route has a
 * subject pattern, the event has a {@code subject} that matches it. Patterns are exact texts or globs with {@code *}.
 * The first matching route, in the order of declaration, handles the event.
 *
 * <p>Exactly one of the targets:
 * <ol>
 *   <li>a {@code processDefinitionKey}: a process instance is started (202);
 *   <li>a {@code messageName} with a business key and/or correlation keys: the message is correlated with the running
 *       instance that has them (200); a business key or correlation key that the event does not carry is a 422, the
 *       message is never correlated more widely than the route says;
 *   <li>a {@code messageName} alone: the message starts a process through its message start event (202).
 * </ol>
 *
 * Business key, correlation keys and variables are {@linkplain ValueSource source expressions}. Without any variable
 * mapping the variables {@code cloudEventId}, {@code cloudEventType}, {@code cloudEventSource}, {@code
 * cloudEventSubject}, {@code cloudEventTime} and {@code cloudEventData} (the data as text) are set.
 */
public final class CloudEventRoute {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private static final Map<String, String> DEFAULT_VARIABLES = Map.of(
            "cloudEventId", "id",
            "cloudEventType", "type",
            "cloudEventSource", "source",
            "cloudEventSubject", "subject?",
            "cloudEventTime", "time?",
            "cloudEventData", "data?");

    private final String id;
    private final EventPattern type;
    private final EventPattern subject;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final ValueSource businessKey;
    private final Map<String, ValueSource> correlationKeys;
    private final Map<String, ValueSource> variables;

    private CloudEventRoute(Builder b) {
        this.id = b.id;
        if (id == null || !ID.matcher(id).matches()) {
            throw invalid(id, "the id must be 1-64 characters of letters, digits, '.', '_' and '-'");
        }
        if (b.type == null || b.type.isBlank()) {
            throw invalid(id, "type is required (an exact event type or a glob such as com.acme.order.*)");
        }
        this.type = pattern(b.type, "type");
        this.subject = b.subject == null || b.subject.isBlank() ? null : pattern(b.subject, "subject");
        this.processDefinitionKey = blankToNull(b.processDefinitionKey);
        this.messageName = blankToNull(b.messageName);
        if ((processDefinitionKey == null) == (messageName == null)) {
            throw invalid(id, "set exactly one of processDefinitionKey and messageName");
        }
        this.tenantId = blankToNull(b.tenantId);
        this.businessKey =
                b.businessKey == null || b.businessKey.isBlank() ? null : source(b.businessKey, "businessKey");
        this.correlationKeys = parseAll(b.correlationKeys, "correlation key");
        if (!correlationKeys.isEmpty() && messageName == null) {
            throw invalid(id, "correlation keys need a messageName");
        }
        this.variables = parseAll(b.variables.isEmpty() ? DEFAULT_VARIABLES : b.variables, "variable");
    }

    /** Starts a route with the given id. */
    public static Builder builder(String id) {
        return new Builder(id);
    }

    private EventPattern pattern(String expression, String what) {
        try {
            return EventPattern.parse(expression);
        } catch (IllegalArgumentException e) {
            throw invalid(id, what + ": " + e.getMessage());
        }
    }

    private Map<String, ValueSource> parseAll(Map<String, String> sources, String what) {
        Map<String, ValueSource> parsed = new LinkedHashMap<>();
        sources.forEach((key, expression) -> {
            if (key == null || key.isBlank()) {
                throw invalid(id, what + " name must not be blank");
            }
            parsed.put(key, source(expression, what + " '" + key + "'"));
        });
        return Map.copyOf(parsed);
    }

    private ValueSource source(String expression, String what) {
        try {
            return ValueSource.parse(expression);
        } catch (IllegalArgumentException e) {
            throw invalid(id, what + ": " + e.getMessage());
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static IllegalArgumentException invalid(String id, String reason) {
        return new IllegalArgumentException("CloudEvents route '%s': %s".formatted(id, reason));
    }

    /** Whether the route handles an event with this type and subject. */
    public boolean matches(String eventType, String eventSubject) {
        return type.matches(eventType) && (subject == null || subject.matches(eventSubject));
    }

    /**
     * Extracts the business key, correlation keys and variables from an event.
     *
     * @throws RequestRejectedException 422 when a required source has no value
     */
    public MappedEvent map(ReceivedEvent event) {
        String key = null;
        if (businessKey != null) {
            Object value = businessKey.extract(event);
            key = value == null ? null : value.toString();
            if (key == null && correlates()) {
                throw RequestRejectedException.unmappable(
                        "the event has no value for the business key (source '%s'); a message is never correlated without it"
                                .formatted(businessKey));
            }
        }
        Map<String, Object> correlation = new HashMap<>();
        correlationKeys.forEach((name, source) -> {
            Object value = source.extract(event);
            if (value == null) {
                throw RequestRejectedException.unmappable(
                        "the event has no value for correlation key '%s' (source '%s')".formatted(name, source));
            }
            correlation.put(name, value);
        });
        Map<String, Object> values = new HashMap<>();
        variables.forEach((name, source) -> {
            Object value = source.extract(event);
            if (value != null) {
                values.put(name, value);
            }
        });
        return new MappedEvent(key, correlation, values);
    }

    /** The route id. */
    public String id() {
        return id;
    }

    /** The pattern of the event type. */
    public String type() {
        return type.toString();
    }

    /** The pattern of the event subject, {@code null} when any (or no) subject matches. */
    public String subject() {
        return subject == null ? null : subject.toString();
    }

    /** The key of the process definition to start, {@code null} when the route handles a message. */
    public String processDefinitionKey() {
        return processDefinitionKey;
    }

    /** The message to correlate (or to start by), {@code null} when the route starts a definition. */
    public String messageName() {
        return messageName;
    }

    /** The tenant of the process definition or message, {@code null} for none. */
    public String tenantId() {
        return tenantId;
    }

    /** Whether the route correlates a message with a running instance (rather than starting one). */
    public boolean correlates() {
        return messageName != null && (businessKey != null || !correlationKeys.isEmpty());
    }

    @Override
    public String toString() {
        return "CloudEventRoute[" + id + ": " + type + (subject == null ? "" : " / " + subject) + "]";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof CloudEventRoute other && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String id;
        private String type;
        private String subject;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();

        private Builder(String id) {
            this.id = id;
        }

        /** The event type to handle: exact, or a glob with {@code *}; required. */
        public Builder type(String type) {
            this.type = type;
            return this;
        }

        /** Only events whose subject matches (exact or glob); without it any event of the type matches. */
        public Builder subject(String subject) {
            this.subject = subject;
            return this;
        }

        /** Start a process instance of this definition key. */
        public Builder processDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate this message (or start by it, when it has no business key and no correlation keys). */
        public Builder messageName(String messageName) {
            this.messageName = messageName;
            return this;
        }

        /** The tenant of the process definition or message. */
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

        /** Correlation keys by variable name. */
        public Builder correlationKeys(Map<String, String> sources) {
            this.correlationKeys.putAll(sources);
            return this;
        }

        /** A process variable to set from a source. */
        public Builder variable(String variable, String source) {
            this.variables.put(variable, source);
            return this;
        }

        /** Process variables by name. */
        public Builder variables(Map<String, String> sources) {
            this.variables.putAll(sources);
            return this;
        }

        /**
         * @throws IllegalArgumentException when the route is invalid
         */
        public CloudEventRoute build() {
            return new CloudEventRoute(this);
        }
    }
}
