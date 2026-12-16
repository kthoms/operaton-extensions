/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

/**
 * Receives every SLA breach. Register it with {@link SlaDeadlinesPlugin#addBreachListener} (a Spring bean of this
 * type is registered by the starter).
 *
 * <p>The listener runs on a job executor thread, inside the transaction of the breach job. An exception fails the job:
 * the engine retries it and finally raises an incident, so a breach is delivered at least once and a listener must
 * be idempotent. Implementations must be thread safe; keep them short, a slow listener holds a job executor thread.
 */
@FunctionalInterface
public interface SlaBreachListener {

    /**
     * Called once per breach, after the deadline passed while the process instance or user task was still running.
     *
     * @param breach what was breached
     */
    void onBreach(SlaBreach breach);
}
