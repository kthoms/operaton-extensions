/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

/** What happens when an event cannot be handed over to Kafka after the transaction committed. */
public enum FailurePolicy {
    /**
     * Log at {@code ERROR} and count like {@link #LOG_AND_COUNT}, and in addition throw a {@link
     * HistoryKafkaException} to the caller of the engine command when the events of the transaction cannot be
     * queued for sending (the after-commit queue is full or the plugin is closed). The engine transaction is
     * already committed and is <em>not</em> rolled back, and the engine skips the remaining {@code COMMITTED}
     * listeners of that command. A send that fails on the sender thread after it was queued is only logged and
     * counted: the command has completed by then. This is the default.
     */
    FAIL,
    /** Log the failure at {@code ERROR} and count it ({@code getFailedCount()}); do not throw. */
    LOG_AND_COUNT
}
