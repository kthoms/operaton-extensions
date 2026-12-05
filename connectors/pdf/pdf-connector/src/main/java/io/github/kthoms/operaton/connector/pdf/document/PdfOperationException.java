/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

/**
 * A PDF operation failed: invalid input, an unsupported template construct, an unreadable or encrypted document, or a
 * limit that was exceeded. Unchecked, so it reaches the engine: the job fails, retries and creates an incident.
 */
public class PdfOperationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PdfOperationException(String message) {
        super(message);
    }

    public PdfOperationException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of a library that parsed a document: the message names the operation and the original exception
     * class only, and the cause is a {@link LibraryFailure} that keeps the original class name and stack frames but
     * neither its message nor its own causes, because parser messages quote document bytes and the chained causes end
     * up in the stored job stack trace.
     */
    public static PdfOperationException libraryFailure(String what, Throwable original) {
        return new PdfOperationException(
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
