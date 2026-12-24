/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.outbound;

import java.time.Duration;
import java.util.Objects;

/**
 * A message to add to a queue. Immutable. {@link #toString()} never shows the body.
 *
 * @param queue the queue name, already checked against the naming rules
 * @param body the text to send before the connection's message encoding is applied
 * @param visibilityTimeout how long the message stays invisible after it was added (a delay), {@code null} for none
 * @param timeToLive how long the message lives, {@code null} for the service default of 7 days, {@link #NEVER} for no
 *     expiry
 */
public record OutboundMessage(String queue, String body, Duration visibilityTimeout, Duration timeToLive) {

    /** The time to live of a message that never expires (the service takes -1). */
    public static final Duration NEVER = Duration.ofSeconds(-1);

    /** The longest delay of a message: 7 days. */
    public static final Duration MAX_VISIBILITY_TIMEOUT = Duration.ofDays(7);

    public OutboundMessage {
        Objects.requireNonNull(queue, "queue");
        Objects.requireNonNull(body, "body");
        if (visibilityTimeout != null
                && (visibilityTimeout.isNegative() || visibilityTimeout.compareTo(MAX_VISIBILITY_TIMEOUT) > 0)) {
            throw new IllegalArgumentException("visibilityTimeout must be between 0 and 7 days");
        }
        if (timeToLive != null && !timeToLive.equals(NEVER) && (timeToLive.isNegative() || timeToLive.isZero())) {
            throw new IllegalArgumentException("timeToLive must be positive, or never");
        }
        if (visibilityTimeout != null
                && timeToLive != null
                && !timeToLive.equals(NEVER)
                && visibilityTimeout.compareTo(timeToLive) >= 0) {
            throw new IllegalArgumentException("visibilityTimeout must be less than timeToLive");
        }
    }

    @Override
    public String toString() {
        return "OutboundMessage[queue=" + queue + ", bodyLength=" + body.length() + "]";
    }
}
