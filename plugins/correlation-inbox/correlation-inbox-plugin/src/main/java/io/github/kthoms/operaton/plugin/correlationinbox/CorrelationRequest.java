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
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A message to correlate, as submitted to {@link CorrelationInbox}. Immutable; build it with
 * {@link #message(String)}.
 *
 * <p>Correlation keys and variables are stored as JSON with their type. Supported values: {@code String},
 * {@code Integer}, {@code Long}, {@code Double}, {@code Boolean}, {@code java.util.Date} and {@code null}.
 * Anything else is refused when the request is built; pass structured data as a JSON string.
 */
public final class CorrelationRequest {

    static final int MAX_NAME = 255;
    static final int MAX_TENANT = 64;

    private final String messageName;
    private final String messageId;
    private final String businessKey;
    private final String tenantId;
    private final boolean withoutTenant;
    private final Map<String, Object> correlationKeys;
    private final Map<String, Object> variables;
    private final Duration ttl;

    private CorrelationRequest(Builder b) {
        this.messageName = b.messageName;
        this.messageId = b.messageId != null ? b.messageId : UUID.randomUUID().toString();
        this.businessKey = b.businessKey;
        this.tenantId = b.tenantId;
        this.withoutTenant = b.withoutTenant;
        this.correlationKeys = Collections.unmodifiableMap(new LinkedHashMap<>(b.correlationKeys));
        this.variables = Collections.unmodifiableMap(new LinkedHashMap<>(b.variables));
        this.ttl = b.ttl;
    }

    /**
     * Starts a request for the message.
     *
     * @param messageName name of the BPMN message (at most 255 characters)
     * @return the builder
     */
    public static Builder message(String messageName) {
        return new Builder(messageName);
    }

    public String messageName() {
        return messageName;
    }

    /** The idempotency id; generated (random) when the builder did not get one. */
    public String messageId() {
        return messageId;
    }

    public String businessKey() {
        return businessKey;
    }

    public String tenantId() {
        return tenantId;
    }

    public boolean withoutTenant() {
        return withoutTenant;
    }

    public Map<String, Object> correlationKeys() {
        return correlationKeys;
    }

    public Map<String, Object> variables() {
        return variables;
    }

    /** The time to live, or null for the plugin's default. */
    public Duration ttl() {
        return ttl;
    }

    /** Builder of a {@link CorrelationRequest}; not thread-safe. */
    public static final class Builder {

        private final String messageName;
        private String messageId;
        private String businessKey;
        private String tenantId;
        private boolean withoutTenant;
        private final Map<String, Object> correlationKeys = new LinkedHashMap<>();
        private final Map<String, Object> variables = new LinkedHashMap<>();
        private Duration ttl;

        private Builder(String messageName) {
            this.messageName = requireText("messageName", messageName, MAX_NAME);
        }

        /**
         * The idempotency id. Submitting the same id again returns the existing entry instead of storing a
         * second message; use the id the sender gives the message (a payment id, a broker message id).
         * Unique per engine database, at most 255 characters. Without it every submit is a new message.
         */
        public Builder messageId(String messageId) {
            this.messageId = requireText("messageId", messageId, MAX_NAME);
            return this;
        }

        /** Only process instances with this business key match. */
        public Builder businessKey(String businessKey) {
            this.businessKey = requireText("businessKey", businessKey, MAX_NAME);
            return this;
        }

        /** Only process instances whose variable {@code name} equals {@code value} match. */
        public Builder correlationKey(String name, Object value) {
            requireText("correlation key name", name, MAX_NAME);
            PayloadCodec.requireSupported("correlation key", name, value);
            correlationKeys.put(name, normalise(value));
            return this;
        }

        public Builder correlationKeys(Map<String, ?> keys) {
            Objects.requireNonNull(keys, "keys").forEach(this::correlationKey);
            return this;
        }

        /** A variable handed to the process instance with the message. */
        public Builder variable(String name, Object value) {
            requireText("variable name", name, MAX_NAME);
            PayloadCodec.requireSupported("variable", name, value);
            variables.put(name, normalise(value));
            return this;
        }

        public Builder variables(Map<String, ?> variables) {
            Objects.requireNonNull(variables, "variables").forEach(this::variable);
            return this;
        }

        /** Only process instances of this tenant match. Without a tenant any tenant may match. */
        public Builder tenantId(String tenantId) {
            this.tenantId = requireText("tenantId", tenantId, MAX_TENANT);
            this.withoutTenant = false;
            return this;
        }

        /** Only process instances without a tenant match. */
        public Builder withoutTenantId() {
            this.tenantId = null;
            this.withoutTenant = true;
            return this;
        }

        /** How long delivery is tried; afterwards the entry is dead ({@link DeadReason#EXPIRED}). Must be positive. */
        public Builder ttl(Duration ttl) {
            Objects.requireNonNull(ttl, "ttl");
            if (ttl.isZero() || ttl.isNegative()) {
                throw new IllegalArgumentException("ttl must be positive, was " + ttl);
            }
            InboxSettings.requireWithinBound("ttl", ttl);
            this.ttl = ttl;
            return this;
        }

        public CorrelationRequest build() {
            return new CorrelationRequest(this);
        }
    }

    /**
     * A {@code java.util.Date} subclass ({@code java.sql.Timestamp}, {@code java.sql.Date}) becomes a plain
     * {@code Date}: {@code Timestamp.equals(Date)} is false, which would make a resend of a message look
     * like a different message.
     */
    private static Object normalise(Object value) {
        return value instanceof java.util.Date date && value.getClass() != java.util.Date.class
                ? new java.util.Date(date.getTime())
                : value;
    }

    static String requireText(String what, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(what + " must not be null or blank");
        }
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(
                    what + " must have at most " + maxLength + " characters, has " + value.length());
        }
        return value;
    }
}
