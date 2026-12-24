/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

/**
 * The cause of a failure whose original exception may carry text that must not reach logs or process history (a
 * URL, a header or a fragment of the server's answer). It keeps the original's class name and stack trace, so that
 * the failure can be diagnosed, and drops its message and its own causes.
 */
public final class RedactedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** @param original the exception whose class and stack trace are kept; its message is not */
    public RedactedCause(Throwable original) {
        super(original == null ? "unknown" : original.getClass().getName(), null, false, true);
        if (original != null) {
            setStackTrace(original.getStackTrace());
        }
    }
}
