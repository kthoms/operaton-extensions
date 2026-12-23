/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What happened to one device token.
 *
 * @param token the device token
 * @param status the outcome
 * @param messageId the provider's id of the accepted message, or {@code null}
 * @param errorCode the provider's error code ({@code UNREGISTERED}, {@code BadDeviceToken}, ...), or {@code null}
 * @param errorMessage a short description of a failure, or {@code null}
 * @param retryable whether a later call can deliver to this token (failed or not attempted tokens only)
 */
public record TokenResult(
        String token, Status status, String messageId, String errorCode, String errorMessage, boolean retryable) {

    /** The outcome for a token. */
    public enum Status {
        /** The provider accepted the message. */
        SENT,
        /** The provider reports the token as unregistered or malformed: remove it. */
        INVALID_TOKEN,
        /** The provider call for this token failed after earlier tokens were accepted. */
        FAILED,
        /** The call stopped before this token, after earlier tokens were accepted. */
        NOT_ATTEMPTED
    }

    public static TokenResult sent(String token, String messageId) {
        return new TokenResult(token, Status.SENT, messageId, null, null, false);
    }

    public static TokenResult invalid(String token, String errorCode, String errorMessage) {
        return new TokenResult(token, Status.INVALID_TOKEN, null, errorCode, errorMessage, false);
    }

    public static TokenResult failed(String token, String errorCode, String errorMessage, boolean retryable) {
        return new TokenResult(token, Status.FAILED, null, errorCode, errorMessage, retryable);
    }

    public static TokenResult notAttempted(String token) {
        return new TokenResult(
                token, Status.NOT_ATTEMPTED, null, null, "not attempted: the call stopped earlier", true);
    }

    /** The result as a serialisable map: token, status, messageId, errorCode, errorMessage, retryable. */
    public Map<String, Object> toMap() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("token", token);
        values.put("status", status.name());
        values.put("messageId", messageId);
        values.put("errorCode", errorCode);
        values.put("errorMessage", errorMessage);
        values.put("retryable", retryable);
        return values;
    }
}
