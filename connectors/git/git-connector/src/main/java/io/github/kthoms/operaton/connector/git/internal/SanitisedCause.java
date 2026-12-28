/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * The cause chained to a {@link io.github.kthoms.operaton.connector.git.GitConnectorException}: a copy of the original
 * exception that keeps its class name and its stack trace and drops its message. The message of a library or I/O
 * exception can carry a path or a revision (a parameter value), a URL, or text the remote sent, and the engine stores
 * the whole cause chain with the incident, so the message is never copied: escaping cannot prove that a free-text
 * message holds no secret or caller-controlled text, so none of it is kept. The original is logged at debug level.
 *
 * <p>Nested causes are copied the same way, with an identity set against cycles and a depth cap.
 */
final class SanitisedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;
    private static final int MAX_DEPTH = 8;

    private SanitisedCause(String className) {
        super(className);
    }

    /** The sanitised copy of {@code original} and of its cause chain. */
    static SanitisedCause of(Throwable original) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(original);
        return copy(original, seen, 0);
    }

    private static SanitisedCause copy(Throwable original, Set<Throwable> seen, int depth) {
        SanitisedCause copy = new SanitisedCause(original.getClass().getName());
        copy.setStackTrace(original.getStackTrace());
        Throwable next = original.getCause();
        if (next != null && depth < MAX_DEPTH && seen.add(next)) {
            copy.initCause(copy(next, seen, depth + 1));
        }
        return copy;
    }
}
