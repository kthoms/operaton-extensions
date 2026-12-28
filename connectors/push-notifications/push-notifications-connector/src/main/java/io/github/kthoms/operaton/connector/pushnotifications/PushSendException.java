/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

/**
 * A provider call failed in a way that is not a per-token result: an HTTP error, an authentication failure, a
 * timeout, a rate limit or an answer that cannot be read. The message never contains a credential or a device token.
 */
public class PushSendException extends PushNotificationsException {

    private final String provider;
    private final int httpStatus;
    private final boolean retryable;

    public PushSendException(String message, String provider, int httpStatus, boolean retryable) {
        super(message);
        this.provider = provider;
        this.httpStatus = httpStatus;
        this.retryable = retryable;
    }

    public PushSendException(String message, String provider, boolean retryable, Throwable cause) {
        super(message, cause);
        this.provider = provider;
        this.httpStatus = -1;
        this.retryable = retryable;
    }

    /** The provider id: {@code fcm} or {@code apns}. */
    public String getProvider() {
        return provider;
    }

    /** The HTTP status of the provider's answer, or -1 when there was none (network failure, timeout). */
    public int getHttpStatus() {
        return httpStatus;
    }

    /** Whether a later attempt can succeed: rate limits, server errors, timeouts; not a rejected payload or key. */
    public boolean isRetryable() {
        return retryable;
    }
}
