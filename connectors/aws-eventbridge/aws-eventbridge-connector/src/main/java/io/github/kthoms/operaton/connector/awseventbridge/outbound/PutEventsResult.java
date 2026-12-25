/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import java.util.Collections;
import java.util.List;

/**
 * What EventBridge answered for a {@code PutEvents} call.
 *
 * @param eventIds one id per entry in call order, {@code null} for an entry that was not accepted, and for every entry
 *     when {@code confirmationReadable} is false
 * @param failures the entries that were not accepted, also after the retries of {@link EventSender}
 * @param confirmationReadable false when AWS confirmed the call without failed entries but the answer did not hold one
 *     event id per entry (the events were accepted, their ids are unknown)
 * @param attempts how often a send was made: 1, or more when failed entries with a retryable error were sent again
 */
public record PutEventsResult(
        List<String> eventIds, List<EntryFailure> failures, boolean confirmationReadable, int attempts) {

    public PutEventsResult {
        eventIds = Collections.unmodifiableList(new java.util.ArrayList<>(eventIds));
        failures = List.copyOf(failures);
    }

    /** The number of entries that were accepted. */
    public int acceptedCount() {
        return eventIds.size() - failures.size();
    }
}
