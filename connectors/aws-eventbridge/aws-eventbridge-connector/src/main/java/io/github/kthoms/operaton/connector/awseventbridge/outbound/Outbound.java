/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/** A delivery to AWS: a batch of events for {@code PutEvents} or a schedule for {@code CreateSchedule}. */
public sealed interface Outbound permits EventBatch, ScheduleSpec {

    /** What is delivered, for messages: the kind and the count, never a value of the call. */
    String description();

    /**
     * What is delivered, for the log: the kind and the identifying fields (source, detail type, bus, schedule name),
     * each cut to 64 characters with control characters replaced; never the detail, the input or an ARN of a target.
     */
    String logSummary();
}
