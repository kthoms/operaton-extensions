/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Configuration of the signed callback endpoint: the shared secret, the accepted clock difference and
 * the allow-lists of what a callback may start or correlate. Nothing is allowed by default: a callback
 * can only start a process definition listed in {@link #getAllowedProcessDefinitions()} and only
 * correlate a message listed in {@link #getAllowedMessages()}. The secret is only ever read from
 * configuration and does not appear in {@link #toString()}, logs or exception messages.
 */
public class CallbackConfig {

    /** The most bytes of a callback body; a larger body is refused with {@code 413} before it is parsed. */
    public static final int MAX_BODY_BYTES = 64 * 1024;

    /** The shortest secret accepted: 32 characters (128 bits when random). */
    public static final int MIN_SECRET_LENGTH = 32;

    private String secret;
    private Duration timestampTolerance = Duration.ofMinutes(5);
    private int rememberedSignatures = 10_000;
    private int stringVariableLimit = N8nConfig.DEFAULT_STRING_VARIABLE_LIMIT;
    private Set<String> allowedMessages = new LinkedHashSet<>();
    private Set<String> allowedProcessDefinitions = new LinkedHashSet<>();

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret == null || secret.isBlank() ? null : secret.trim();
    }

    public Duration getTimestampTolerance() {
        return timestampTolerance;
    }

    public void setTimestampTolerance(Duration timestampTolerance) {
        this.timestampTolerance = timestampTolerance;
    }

    public int getRememberedSignatures() {
        return rememberedSignatures;
    }

    public void setRememberedSignatures(int rememberedSignatures) {
        this.rememberedSignatures = rememberedSignatures;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Set<String> getAllowedMessages() {
        return allowedMessages;
    }

    public void setAllowedMessages(Set<String> allowedMessages) {
        this.allowedMessages = allowedMessages == null ? new LinkedHashSet<>() : new LinkedHashSet<>(allowedMessages);
    }

    public Set<String> getAllowedProcessDefinitions() {
        return allowedProcessDefinitions;
    }

    public void setAllowedProcessDefinitions(Set<String> allowedProcessDefinitions) {
        this.allowedProcessDefinitions = allowedProcessDefinitions == null
                ? new LinkedHashSet<>()
                : new LinkedHashSet<>(allowedProcessDefinitions);
    }

    /** A field-wise copy. */
    CallbackConfig copy() {
        CallbackConfig copy = new CallbackConfig();
        copy.secret = secret;
        copy.timestampTolerance = timestampTolerance;
        copy.rememberedSignatures = rememberedSignatures;
        copy.stringVariableLimit = stringVariableLimit;
        copy.allowedMessages = new LinkedHashSet<>(allowedMessages);
        copy.allowedProcessDefinitions = new LinkedHashSet<>(allowedProcessDefinitions);
        return copy;
    }

    /**
     * Checks the configuration.
     *
     * @throws N8nException naming the property that is missing or invalid
     */
    void validate() {
        if (secret == null) {
            throw new N8nException("callback.secret is required (the shared secret n8n signs callbacks with)");
        }
        if (secret.length() < MIN_SECRET_LENGTH) {
            throw new N8nException("callback.secret must be at least " + MIN_SECRET_LENGTH + " characters");
        }
        if (timestampTolerance == null
                || timestampTolerance.isZero()
                || timestampTolerance.isNegative()
                || timestampTolerance.compareTo(Duration.ofHours(1)) > 0) {
            throw new N8nException("callback.timestamp-tolerance must be a positive duration of at most 1 hour, was "
                    + timestampTolerance);
        }
        if (rememberedSignatures < 1 || rememberedSignatures > 1_000_000) {
            throw new N8nException(
                    "callback.remembered-signatures must be between 1 and 1000000, was " + rememberedSignatures);
        }
        if (stringVariableLimit < 1 || stringVariableLimit > N8nConfig.MAX_STRING_VARIABLE_LIMIT) {
            throw new N8nException("callback.string-variable-limit must be between 1 and "
                    + N8nConfig.MAX_STRING_VARIABLE_LIMIT + ", was " + stringVariableLimit);
        }
        if (allowedMessages.isEmpty() && allowedProcessDefinitions.isEmpty()) {
            throw new N8nException(
                    "callback: set callback.allowed-messages and/or callback.allowed-process-definitions;"
                            + " a callback can only correlate or start what is listed there");
        }
    }

    @Override
    public String toString() {
        return "CallbackConfig[timestampTolerance=" + timestampTolerance + ", rememberedSignatures="
                + rememberedSignatures + ", allowedMessages=" + allowedMessages + ", allowedProcessDefinitions="
                + allowedProcessDefinitions + ", secret hidden]";
    }
}
