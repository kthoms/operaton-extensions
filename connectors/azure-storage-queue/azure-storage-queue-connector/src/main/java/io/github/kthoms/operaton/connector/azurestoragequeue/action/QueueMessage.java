/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.action;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A message read by {@code receive} or {@code peek}, with the body decoded.
 *
 * @param messageId the id the service assigned
 * @param popReceipt the receipt that deletes the message; {@code null} for a peeked message
 * @param body the decoded text
 * @param dequeueCount how often the message was received, this time included
 * @param insertionTime when the message was added
 * @param expirationTime when the message expires
 * @param timeNextVisible when a received message becomes visible again; {@code null} when peeked
 */
public record QueueMessage(
        String messageId,
        String popReceipt,
        String body,
        long dequeueCount,
        Instant insertionTime,
        Instant expirationTime,
        Instant timeNextVisible) {

    /** The message as a map with the keys of the documentation; times are ISO-8601 texts; absent values are omitted. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("messageId", messageId);
        if (popReceipt != null) {
            map.put("popReceipt", popReceipt);
        }
        map.put("body", body);
        map.put("dequeueCount", dequeueCount);
        if (insertionTime != null) {
            map.put("insertionTime", insertionTime.toString());
        }
        if (expirationTime != null) {
            map.put("expirationTime", expirationTime.toString());
        }
        if (timeNextVisible != null) {
            map.put("timeNextVisible", timeNextVisible.toString());
        }
        return map;
    }

    @Override
    public String toString() {
        return "QueueMessage[messageId=" + messageId + ", dequeueCount=" + dequeueCount + "]";
    }
}
