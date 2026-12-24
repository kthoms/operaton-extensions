/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * A stand-in for an exception whose message may quote a value of the process or a row: the message is the class name of
 * the original, the stack trace is the original's, and the cause chain is redacted the same way. Keeps the root cause
 * visible in an incident's stack trace without letting a value into the process history. Same shape as the AWS
 * EventBridge connector's class of this name (this repository, Apache-2.0).
 */
public final class RedactedCause extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The longest cause chain that is copied; a deeper one ends there. */
    static final int MAX_DEPTH = 16;

    private RedactedCause(String className, Throwable cause) {
        super(className, cause, false, true);
    }

    /**
     * @param original the exception whose message may quote values; {@code null} gives {@code null}
     * @return a stand-in with the class name as its message, the stack trace of the original and a redacted cause chain
     *     of at most {@value #MAX_DEPTH} links; a cycle or a deeper chain ends there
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
