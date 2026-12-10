/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A spreadsheet operation failed: invalid input, an unreadable document, a value that does not fit its column type or
 * a limit that was exceeded. Unchecked, so it reaches the engine: the job fails, retries and creates an incident.
 * Messages name parameters, rows and columns, never cell values.
 */
public class SpreadsheetOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(SpreadsheetOperationException.class);

    public SpreadsheetOperationException(String message) {
        super(message);
    }

    public SpreadsheetOperationException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that parsed or wrote a document: the message names the operation and the original
     * exception class only, and the cause is a {@link LibraryFailure} that keeps the original class name and stack
     * frames but neither its message nor its own causes, because parser messages can quote document content and the
     * chained causes end up in the stored job stack trace.
     */
    public static SpreadsheetOperationException libraryFailure(String what, Throwable original) {
        // the engine log (at DEBUG, not the stored incident) keeps the full original for the operator
        LOG.debug("{}", what, original);
        return new SpreadsheetOperationException(
                "%s (%s)".formatted(what, original.getClass().getSimpleName()), new LibraryFailure(original));
    }

    /** The original library exception without its message and causes: class name and stack frames only. */
    public static final class LibraryFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        LibraryFailure(Throwable original) {
            super(original.getClass().getName(), null, false, true);
            setStackTrace(original.getStackTrace());
        }
    }
}
