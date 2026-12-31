/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A feed operation failed: invalid input or configuration, a refused or failed download, a feed that is not
 * well-formed RSS or Atom, a feed over a limit. Unchecked, so it reaches the engine: the job fails, retries and creates
 * an incident. Messages name parameters, entries by position and hosts, never feed content, URL paths or query strings
 * (a feed URL can carry a secret token).
 */
public class RssConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(RssConnectorException.class);

    public RssConnectorException(String message) {
        super(message);
    }

    public RssConnectorException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that read the feed: the message names the operation and the original exception class
     * only, and the cause is a {@link LibraryFailure} that keeps the original class name and stack frames but neither
     * its message nor its own causes, because parser messages can quote feed content and the chained causes end up in
     * the stored job stack trace.
     *
     * @param what what failed, for the message
     * @param original the library's exception
     * @return the exception to throw
     */
    public static RssConnectorException libraryFailure(String what, Throwable original) {
        // the class only: the message of the original can quote feed content
        LOG.debug("{} ({})", what, original.getClass().getName());
        return new RssConnectorException(
                "%s (%s)".formatted(what, original.getClass().getSimpleName()), new LibraryFailure(original));
    }

    /** The original library exception without its message and causes: class name and stack frames only. */
    public static final class LibraryFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /** @param original the exception whose class name and stack frames are kept */
        public LibraryFailure(Throwable original) {
            super(original.getClass().getName(), null, false, true);
            setStackTrace(original.getStackTrace());
        }
    }
}
