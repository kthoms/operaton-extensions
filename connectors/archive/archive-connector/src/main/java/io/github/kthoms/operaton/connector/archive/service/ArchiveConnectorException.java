/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

/**
 * An archive operation failed: invalid input, a refused entry (a path that leaves the archive, a link, an encrypted
 * entry), a limit that was exceeded, or an archive that cannot be read. Unchecked, so it reaches the engine: the job
 * fails, retries and creates an incident. Messages name parameters, entries by their position and limits by their
 * property name; they never contain entry names, file content or other data of the archive.
 */
public class ArchiveConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ArchiveConnectorException(String message) {
        super(message);
    }

    public ArchiveConnectorException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * A failure of the archive library: the message names what failed and the original exception class only, and the
     * cause is a {@link LibraryFailure} that keeps the original class name and stack frames but neither its message
     * nor its own causes, because library messages quote entry names and the chained causes end up in the stored job
     * stack trace.
     */
    public static ArchiveConnectorException libraryFailure(String what, Throwable original) {
        return new ArchiveConnectorException(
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
