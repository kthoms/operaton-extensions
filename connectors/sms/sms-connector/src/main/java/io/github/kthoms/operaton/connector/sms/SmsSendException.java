/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

/**
 * The provider did not accept a message: an HTTP error, a provider error code, or an answer that
 * cannot be read. The message never contains a credential, and phone numbers in it are masked.
 */
public class SmsSendException extends SmsException {

    private final String provider;
    private final int httpStatus;
    private final String providerCode;

    public SmsSendException(String message, String provider, int httpStatus, String providerCode) {
        super(message);
        this.provider = provider;
        this.httpStatus = httpStatus;
        this.providerCode = providerCode;
    }

    public SmsSendException(String message, String provider, Throwable cause) {
        super(message, cause);
        this.provider = provider;
        this.httpStatus = -1;
        this.providerCode = null;
    }

    /** The provider id: {@code twilio}, {@code vonage} or {@code http}. */
    public String getProvider() {
        return provider;
    }

    /** The HTTP status of the provider's answer, or -1 when there was none (network failure, timeout). */
    public int getHttpStatus() {
        return httpStatus;
    }

    /** The provider's own error code (Twilio error code, Vonage status), or {@code null}. */
    public String getProviderCode() {
        return providerCode;
    }
}
