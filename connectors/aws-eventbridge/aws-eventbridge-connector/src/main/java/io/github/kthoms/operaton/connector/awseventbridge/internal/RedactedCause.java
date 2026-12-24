/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.internal;

/**
 * The cause of a connector failure with its message removed: the message of a library exception quotes the input or
 * the text of the answer of AWS, so only the class name is kept, with the original stack trace and the cause chain
 * redacted the same way. Keeps the root cause visible in an incident stack trace without leaking a value.
 */
public final class RedactedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private RedactedCause(String className, Throwable cause) {
        super(className, cause, false, true);
    }

    /**
     * @param original the exception whose message may hold input or text from AWS; {@code null} gives {@code null}
     * @return a stand-in with the class name as its message, the stack trace of the original and a redacted cause
     */
    public static RedactedCause of(Throwable original) {
        if (original == null) {
            return null;
        }
        Throwable next = original.getCause() == original ? null : original.getCause();
        RedactedCause redacted = new RedactedCause(original.getClass().getName(), of(next));
        redacted.setStackTrace(original.getStackTrace());
        return redacted;
    }
}
