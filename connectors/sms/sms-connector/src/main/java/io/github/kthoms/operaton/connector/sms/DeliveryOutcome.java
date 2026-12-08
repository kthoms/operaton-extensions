/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

/** The provider-neutral meaning of a delivery status reported by a callback. */
public enum DeliveryOutcome {
    /** The handset received the message (Twilio {@code delivered}/{@code read}, Vonage {@code delivered}). */
    DELIVERED,
    /** The message will not arrive (failed, undelivered, expired, rejected, canceled). */
    FAILED,
    /** The provider reports a final state without delivery information (Vonage {@code unknown}). */
    UNKNOWN,
    /** An intermediate state (queued, sent, accepted, buffered); not correlated. */
    PENDING;

    /** Whether this outcome ends the delivery and is correlated into the process. */
    public boolean isFinal() {
        return this != PENDING;
    }
}
