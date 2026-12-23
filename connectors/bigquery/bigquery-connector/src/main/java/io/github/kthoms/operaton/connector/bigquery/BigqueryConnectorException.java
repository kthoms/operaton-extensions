/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

/**
 * A failure of the BigQuery connector: invalid configuration or input, a BigQuery job that ended with an error, a
 * call that ran into its deadline or a size cap. A plain {@link RuntimeException}, never a BPMN error, so a failing
 * service task fails its job, retries and creates an incident. Messages carry the context of the failure (operation,
 * job id, reason, location) and never a secret.
 */
public class BigqueryConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The longest message kept; process-variable and BigQuery text beyond it is cut. */
    private static final int MAX_LENGTH = 2000;

    public BigqueryConnectorException(String message) {
        super(clean(message));
    }

    public BigqueryConnectorException(String message, Throwable cause) {
        super(clean(message), cleanCause(cause));
    }

    /**
     * A cause may carry the same text (a number parser quotes its input, an SDK exception quotes a response): it is
     * replaced by a copy without secrets and control characters. A cause that is already one of ours, or such a copy,
     * is clean.
     */
    private static Throwable cleanCause(Throwable cause) {
        if (cause == null || cause instanceof BigqueryConnectorException || BigqueryConnection.isSanitized(cause)) {
            return cause;
        }
        return BigqueryConnection.sanitized(cause);
    }

    /**
     * The one chokepoint for text that reaches an exception message or a log line: every control character (CR, LF,
     * tab, escape, ...) becomes an underscore, so process-variable or BigQuery text cannot forge a log line, and the
     * text is cut at {@value #MAX_LENGTH} characters. {@code null} stays {@code null}.
     */
    public static String clean(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = text.replaceAll("\\p{Cntrl}", "_");
        return cleaned.length() > MAX_LENGTH ? cleaned.substring(0, MAX_LENGTH) + "..." : cleaned;
    }
}
