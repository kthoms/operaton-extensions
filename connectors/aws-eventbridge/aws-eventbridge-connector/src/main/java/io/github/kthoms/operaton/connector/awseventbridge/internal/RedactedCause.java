/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * The cause of a connector failure with its message removed: the message of a library exception quotes the input or
 * the text of the answer of AWS, so only the class name is kept, with the original stack trace and the cause chain
 * redacted the same way. Keeps the root cause visible in an incident stack trace without leaking a value.
 */
public final class RedactedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The longest cause chain that is copied; a deeper one ends with a marker. */
    static final int MAX_DEPTH = 16;

    private RedactedCause(String className, Throwable cause) {
        super(className, cause, false, true);
    }

    /**
     * @param original the exception whose message may hold input or text from AWS; {@code null} gives {@code null}
     * @return a stand-in with the class name as its message, the stack trace of the original and a redacted cause
     *     chain of at most {@value #MAX_DEPTH} links; a cycle or a deeper chain ends there
     */
    public static RedactedCause of(Throwable original) {
        if (original == null) {
            return null;
        }
        List<Throwable> chain = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = original;
        while (current != null && chain.size() < MAX_DEPTH && seen.add(current)) {
            chain.add(current);
            current = current.getCause();
        }
        RedactedCause redacted = null;
        for (int i = chain.size() - 1; i >= 0; i--) {
            redacted = new RedactedCause(chain.get(i).getClass().getName(), redacted);
            redacted.setStackTrace(chain.get(i).getStackTrace());
        }
        return redacted;
    }
}
