/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import java.time.Instant;

/**
 * A message read from a queue. The text is what the queue holds (still Base64 encoded for a connection with {@code
 * message-encoding: BASE64}); {@link #toString()} never shows it.
 *
 * @param messageId the id the service assigned
 * @param popReceipt the receipt that deletes or updates the message; {@code null} for a peeked message
 * @param text the stored text
 * @param dequeueCount how often the message was received, this time included; 0 for a message that was only peeked
 *     and never received
 * @param insertionTime when the message was added, {@code null} when the service gave none
 * @param expirationTime when the message expires, {@code null} when the service gave none
 * @param timeNextVisible when a received message becomes visible again; {@code null} for a peeked message
 */
public record ReceivedMessage(
        String messageId,
        String popReceipt,
        String text,
        long dequeueCount,
        Instant insertionTime,
        Instant expirationTime,
        Instant timeNextVisible) {

    @Override
    public String toString() {
        return "ReceivedMessage[messageId=" + messageId + ", dequeueCount=" + dequeueCount + "]";
    }
}
