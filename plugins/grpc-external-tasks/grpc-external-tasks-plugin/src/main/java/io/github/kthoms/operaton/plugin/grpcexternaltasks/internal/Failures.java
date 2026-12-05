/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

/**
 * Describes a failure for the log without its messages: exception messages of the engine and of libraries
 * can quote process data (a JSON parser quotes the text it read), so the log gets the class names of the
 * exception and its causes only.
 */
final class Failures {

    private Failures() {}

    static String describe(Throwable failure) {
        StringBuilder text = new StringBuilder();
        int depth = 0;
        for (Throwable t = failure; t != null && depth < 8; t = t.getCause(), depth++) {
            if (depth > 0) {
                text.append(" <- ");
            }
            text.append(t.getClass().getName());
        }
        return text.toString();
    }
}
