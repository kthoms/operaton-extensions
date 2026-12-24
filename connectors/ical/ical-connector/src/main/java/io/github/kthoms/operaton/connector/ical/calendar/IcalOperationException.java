/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An iCalendar operation failed: invalid input, an unreadable or oversized calendar, a recurrence that produces too
 * many occurrences, a refused or failed download. Unchecked, so it reaches the engine: the job fails, retries and
 * creates an incident. Messages name parameters, events by UID and hosts, never calendar content, URL paths or query
 * strings (a calendar URL can carry a secret token).
 */
public class IcalOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(IcalOperationException.class);

    public IcalOperationException(String message) {
        super(message);
    }

    public IcalOperationException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that parsed or wrote a calendar: the message names the operation and the original
     * exception class only, and the cause is a {@link LibraryFailure} that keeps the original class name and stack
     * frames but neither its message nor its own causes, because parser messages can quote calendar content and the
     * chained causes end up in the stored job stack trace.
     */
    public static IcalOperationException libraryFailure(String what, Throwable original) {
        // the class only: the message of the original can quote calendar content (personal data)
        LOG.debug("{} ({})", what, original.getClass().getName());
        return new IcalOperationException(
                "%s (%s)".formatted(what, original.getClass().getSimpleName()), new LibraryFailure(original));
    }

    /** The original library exception without its message and causes: class name and stack frames only. */
    public static final class LibraryFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public LibraryFailure(Throwable original) {
            super(original.getClass().getName(), null, false, true);
            setStackTrace(original.getStackTrace());
        }
    }
}
