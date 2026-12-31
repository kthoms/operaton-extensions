/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.internal;

import org.apache.solr.common.SolrException;

/**
 * The cause of a connector exception that stands for Solr's refusal of a write: it keeps the stack trace of the
 * original, so an incident shows where the failure came from, and replaces its message with the class name and the
 * HTTP status, because Solr's message quotes field values of the document and lands in the engine history (ERR-7). The
 * causes of the original are copied the same way.
 */
public final class RedactedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;
    private static final int MAX_DEPTH = 10;

    /** A copy of {@code original} and of its causes that keeps the stack traces and drops the messages. */
    public RedactedCause(Throwable original) {
        this(original, 0);
    }

    private RedactedCause(Throwable original, int depth) {
        super(describe(original), cause(original, depth));
        setStackTrace(original.getStackTrace());
    }

    private static Throwable cause(Throwable original, int depth) {
        Throwable cause = original.getCause();
        return cause == null || cause == original || depth >= MAX_DEPTH ? null : new RedactedCause(cause, depth + 1);
    }

    private static String describe(Throwable original) {
        int code = original instanceof SolrException solr ? solr.code() : 0;
        return original.getClass().getName() + (code > 0 ? " (HTTP " + code + ")" : "");
    }
}
