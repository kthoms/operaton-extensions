/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

/** What happens when history documents cannot be written to OpenSearch after the transaction committed. */
public enum FailurePolicy {
    /**
     * Log at {@code ERROR} and count like {@link #LOG_AND_COUNT}, and in addition throw a {@link
     * HistoryOpenSearchException} to the caller of the engine command when the documents of the transaction cannot
     * be queued (the queue is full or the plugin is closed). The engine transaction is already committed and is
     * <em>not</em> rolled back, and the engine skips the remaining {@code COMMITTED} listeners of that command.
     * Write errors happen later, on the writer thread, and are logged and counted. This is the default.
     */
    FAIL,
    /** Log the failure at {@code ERROR} and count it ({@code getFailedCount()}); do not throw. */
    LOG_AND_COUNT
}
