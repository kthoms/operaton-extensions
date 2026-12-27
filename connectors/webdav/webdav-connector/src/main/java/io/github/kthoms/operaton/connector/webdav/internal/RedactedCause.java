/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

/**
 * The cause of a failure whose original exception may carry text that must not reach logs or process history (a
 * URL, a header or a fragment of the server's answer). It keeps the original's class name and stack trace, so that
 * the failure can be diagnosed, and drops its message. Its causes are kept, each redacted the same way.
 */
public final class RedactedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private static final int MAX_CAUSES = 10;

    /** @param original the exception whose class and stack trace are kept; its message is not */
    public RedactedCause(Throwable original) {
        this(original, 0);
    }

    private RedactedCause(Throwable original, int depth) {
        super(original == null ? "unknown" : original.getClass().getName(), causeOf(original, depth), false, true);
        if (original != null) {
            setStackTrace(original.getStackTrace());
        }
    }

    private static Throwable causeOf(Throwable original, int depth) {
        Throwable next = original == null ? null : original.getCause();
        return next == null || next == original || depth >= MAX_CAUSES ? null : new RedactedCause(next, depth + 1);
    }
}
