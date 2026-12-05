/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import io.github.kthoms.operaton.connector.webhook.auth.RequestVerifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One webhook endpoint: what is verified and what a delivery does in the engine. Immutable and validated on
 * construction ({@link #builder(String)}): an invalid route never goes live.
 *
 * <p>The route {@link #id()} is the last segment of the URL ({@code /operaton-webhooks/<id>}).
 *
 * <p>What a delivery does, in this order (the dispatch order of the mail connector's routes):
 * <ol>
 *   <li>a {@code messageName} with a business key or correlation keys present: the message is correlated with the
 *       running instance that has them (200);
 *   <li>otherwise, with a {@code processDefinitionKey}: a process instance is started (202);
 *   <li>otherwise, with only a {@code messageName}: the message starts a process through its message start event
 *       (202).
 * </ol>
 *
 * Business key, correlation keys, variables and the idempotency key are {@linkplain ValueSource source expressions}.
 * Without any variable mapping, the variable {@code payload} receives the body text.
 *
 * <p>A route needs at least one {@link RequestVerifier} unless it is explicitly declared unauthenticated.
 */
public final class WebhookRoute {

    /** The default limit of a request body: 1 MiB. */
    public static final long DEFAULT_MAX_BODY_SIZE = 1024 * 1024;

    /** The default time an idempotency key is remembered: 24 hours. */
    public static final Duration DEFAULT_IDEMPOTENCY_TTL = Duration.ofHours(24);

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final long MAX_BODY_SIZE_LIMIT = 256L * 1024 * 1024;

    private final String id;
    private final String processDefinitionKey;
    private final String messageName;
    private final String tenantId;
    private final ValueSource businessKey;
    private final Map<String, ValueSource> correlationKeys;
    private final Map<String, ValueSource> variables;
    private final BodyFormat bodyFormat;
    private final long maxBodySize;
    private final List<RequestVerifier> verifiers;
    private final ValueSource idempotencyKey;
    private final Duration idempotencyTtl;
    private final DuplicateResponse onDuplicate;
    private final String idempotencyVariable;
    private final boolean needsJson;

    private WebhookRoute(Builder b) {
        this.id = b.id;
        if (id == null || !ID.matcher(id).matches()) {
            throw invalid(id, "the id must be 1-64 characters of letters, digits, '-' and '_' (it is a URL segment)");
        }
        this.processDefinitionKey = blankToNull(b.processDefinitionKey);
        this.messageName = blankToNull(b.messageName);
        if (processDefinitionKey == null && messageName == null) {
            throw invalid(id, "set processDefinitionKey and/or messageName");
        }
        this.tenantId = blankToNull(b.tenantId);
        this.businessKey =
                b.businessKey == null || b.businessKey.isBlank() ? null : source(b.businessKey, "businessKey");
        this.correlationKeys = parseAll(b.correlationKeys, "correlation key");
        if (!correlationKeys.isEmpty() && messageName == null) {
            throw invalid(id, "correlation keys need a messageName");
        }
        Map<String, String> variableSources = b.variables.isEmpty() ? Map.of("payload", "body") : b.variables;
        this.variables = parseAll(variableSources, "variable");
        this.bodyFormat = Objects.requireNonNull(b.bodyFormat, "bodyFormat");
        if (b.maxBodySize < 1 || b.maxBodySize > MAX_BODY_SIZE_LIMIT) {
            throw invalid(id, "maxBodySize must be between 1 byte and 256 MiB");
        }
        this.maxBodySize = b.maxBodySize;
        this.verifiers = List.copyOf(b.verifiers);
        if (verifiers.isEmpty() && !b.allowUnauthenticated) {
            throw invalid(
                    id,
                    "no authentication configured: add a token or HMAC signature, or declare the route unauthenticated explicitly");
        }
        if (!verifiers.isEmpty() && b.allowUnauthenticated) {
            throw invalid(id, "the route cannot be both unauthenticated and have a verifier");
        }
        this.idempotencyKey = b.idempotencyKey == null || b.idempotencyKey.isBlank()
                ? null
                : source(b.idempotencyKey, "idempotencyKey");
        this.idempotencyTtl = b.idempotencyTtl;
        if (idempotencyTtl == null || idempotencyTtl.isZero() || idempotencyTtl.isNegative()) {
            throw invalid(id, "idempotencyTtl must be positive");
        }
        this.onDuplicate = Objects.requireNonNull(b.onDuplicate, "onDuplicate");
        this.idempotencyVariable = blankToNull(b.idempotencyVariable);
        if (idempotencyVariable != null && idempotencyKey == null) {
            throw invalid(id, "idempotencyVariable needs an idempotencyKey");
        }
        this.needsJson = allSources().stream().anyMatch(ValueSource::requiresJson);
        if (bodyFormat == BodyFormat.RAW && needsJson) {
            ValueSource offender = allSources().stream()
                    .filter(ValueSource::requiresJson)
                    .findFirst()
                    .orElseThrow();
            throw invalid(id, "source '%s' needs JSON, but bodyFormat is RAW".formatted(offender));
        }
    }

    /** Starts a route with the given id. */
    public static Builder builder(String id) {
        return new Builder(id);
    }

    private List<ValueSource> allSources() {
        List<ValueSource> all = new ArrayList<>(correlationKeys.values());
        all.addAll(variables.values());
        if (businessKey != null) {
            all.add(businessKey);
        }
        if (idempotencyKey != null) {
            all.add(idempotencyKey);
        }
        return all;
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
        return new IllegalArgumentException("Webhook route '%s': %s".formatted(id, reason));
    }

    /**
     * Extracts business key, correlation keys, variables and the idempotency key from a delivery.
     *
     * @throws RequestRejectedException 422 when a required source has no value
     */
    public MappedRequest map(ParsedRequest request) {
        String key = null;
        if (businessKey != null) {
            Object value = businessKey.extract(request);
            key = value == null ? null : value.toString();
        }
        Map<String, Object> correlation = new HashMap<>();
        correlationKeys.forEach((name, source) -> {
            Object value = source.extract(request);
            if (value == null) {
                throw RequestRejectedException.unmappable(
                        "the delivery has no value for correlation key '%s' (source '%s')".formatted(name, source));
            }
            correlation.put(name, value);
        });
        Map<String, Object> values = new HashMap<>();
        variables.forEach((name, source) -> {
            Object value = source.extract(request);
            if (value != null) {
                values.put(name, value);
            }
        });
        String idempotency = null;
        if (idempotencyKey != null) {
            Object value = idempotencyKey.extract(request);
            if (value != null) {
                idempotency = value.toString();
                if (idempotency.isBlank() || idempotency.length() > 255) {
                    throw RequestRejectedException.unmappable(
                            "the idempotency key (source '%s') must be 1-255 characters".formatted(idempotencyKey));
                }
                if (idempotencyVariable != null) {
                    values.put(idempotencyVariable, idempotency);
                }
            }
        }
        return new MappedRequest(key, correlation, values, idempotency);
    }

    /** The route id, the last segment of its URL. */
    public String id() {
        return id;
    }

    /** The key of the process definition to start, {@code null} when the route only handles a message. */
    public String processDefinitionKey() {
        return processDefinitionKey;
    }

    /** The message to correlate (or to start by), {@code null} when the route only starts a definition. */
    public String messageName() {
        return messageName;
    }

    /** The tenant of the process definition or message, {@code null} for none. */
    public String tenantId() {
        return tenantId;
    }

    /** The business key source, {@code null} when none. */
    public ValueSource businessKey() {
        return businessKey;
    }

    /** The correlation key sources by variable name. */
    public Map<String, ValueSource> correlationKeys() {
        return correlationKeys;
    }

    /** The variable sources by variable name. */
    public Map<String, ValueSource> variables() {
        return variables;
    }

    /** How the body is interpreted. */
    public BodyFormat bodyFormat() {
        return bodyFormat;
    }

    /** The largest accepted body in bytes. */
    public long maxBodySize() {
        return maxBodySize;
    }

    /** The verifiers that must all pass; empty only for an explicitly unauthenticated route. */
    public List<RequestVerifier> verifiers() {
        return verifiers;
    }

    /** The idempotency key source, {@code null} when deliveries are not deduplicated. */
    public ValueSource idempotencyKey() {
        return idempotencyKey;
    }

    /** How long an idempotency key is remembered after a successful delivery. */
    public Duration idempotencyTtl() {
        return idempotencyTtl;
    }

    /** The answer to a duplicate delivery. */
    public DuplicateResponse onDuplicate() {
        return onDuplicate;
    }

    /** Whether any source reads the body as JSON. */
    public boolean needsJson() {
        return needsJson;
    }

    /** Whether a delivery correlates a message (given the business key and correlation keys it carries). */
    boolean correlates(MappedRequest mapped) {
        return messageName != null
                && (mapped.businessKey() != null || !mapped.correlationKeys().isEmpty());
    }

    @Override
    public String toString() {
        return "WebhookRoute[" + id + "]";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof WebhookRoute other && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    /** Builder; not thread-safe. Defaults: body format AUTO, 1 MiB, 24 h idempotency, 409 on duplicates. */
    public static final class Builder {
        private final String id;
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private final Map<String, String> correlationKeys = new LinkedHashMap<>();
        private final Map<String, String> variables = new LinkedHashMap<>();
        private BodyFormat bodyFormat = BodyFormat.AUTO;
        private long maxBodySize = DEFAULT_MAX_BODY_SIZE;
        private final List<RequestVerifier> verifiers = new ArrayList<>();
        private boolean allowUnauthenticated;
        private String idempotencyKey;
        private Duration idempotencyTtl = DEFAULT_IDEMPOTENCY_TTL;
        private DuplicateResponse onDuplicate = DuplicateResponse.CONFLICT;
        private String idempotencyVariable;

        private Builder(String id) {
            this.id = id;
        }

        /** Start a process instance of this definition key (when no message is correlated). */
        public Builder processDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        /** Correlate this message (or start by it, when it has a message start event and nothing to correlate to). */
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

        /** A process variable to set from a source. Without any, {@code payload} is set to the body text. */
        public Builder variable(String variable, String source) {
            this.variables.put(variable, source);
            return this;
        }

        /** Process variables by name. */
        public Builder variables(Map<String, String> sources) {
            this.variables.putAll(sources);
            return this;
        }

        /** How the body is interpreted. */
        public Builder bodyFormat(BodyFormat bodyFormat) {
            this.bodyFormat = Objects.requireNonNull(bodyFormat, "bodyFormat");
            return this;
        }

        /** The largest accepted body in bytes. */
        public Builder maxBodySize(long bytes) {
            this.maxBodySize = bytes;
            return this;
        }

        /** Adds a verifier; all of them must pass. */
        public Builder verifier(RequestVerifier verifier) {
            this.verifiers.add(Objects.requireNonNull(verifier, "verifier"));
            return this;
        }

        /**
         * Declares that anyone who knows the URL may post. Without this, a route without a verifier is invalid.
         */
        public Builder allowUnauthenticated(boolean allow) {
            this.allowUnauthenticated = allow;
            return this;
        }

        /** Source expression of the idempotency key, for example {@code header:X-GitHub-Delivery} or {@code $.id}. */
        public Builder idempotencyKey(String source) {
            this.idempotencyKey = source;
            return this;
        }

        /** How long a key is remembered after a successful delivery. */
        public Builder idempotencyTtl(Duration ttl) {
            this.idempotencyTtl = ttl;
            return this;
        }

        /** The answer to a duplicate delivery. */
        public Builder onDuplicate(DuplicateResponse onDuplicate) {
            this.onDuplicate = Objects.requireNonNull(onDuplicate, "onDuplicate");
            return this;
        }

        /** Also sets the idempotency key as this process variable, so the process can detect duplicates itself. */
        public Builder idempotencyVariable(String variable) {
            this.idempotencyVariable = variable;
            return this;
        }

        /**
         * @throws IllegalArgumentException when the route is invalid
         */
        public WebhookRoute build() {
            return new WebhookRoute(this);
        }
    }
}
