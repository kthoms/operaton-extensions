/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.operation;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector, the value of the {@code operation} parameter. */
public enum IcalOperation {
    /** Creates an iCalendar file with one event: a publication, an invitation (REQUEST) or a cancellation (CANCEL). */
    CREATE_EVENT,
    /** Reads the events of an iCalendar file into a list of maps. */
    PARSE,
    /** Expands the recurring events of an iCalendar file into the occurrences of a time window. */
    EXPAND,
    /** Calculates the busy and the free times of a time window from an iCalendar file. */
    FREE_BUSY,
    /** Downloads an iCalendar file from an allowed host, or from a configured calendar source with its credentials. */
    FETCH,
    /** Queries a configured CalDAV collection with a calendar-query REPORT for the events of a time window. */
    CALDAV_REPORT;

    /**
     * Parses an operation name, case-insensitively.
     *
     * @throws IcalOperationException for an unknown name
     */
    public static IcalOperation parse(String name) {
        String normalized = name.trim().toUpperCase(Locale.ROOT);
        for (IcalOperation operation : values()) {
            if (operation.name().equals(normalized)) {
                return operation;
            }
        }
        throw new IcalOperationException("Unknown operation; known: %s".formatted(Arrays.toString(values())));
    }
}
