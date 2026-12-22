/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.spring;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Hands a breach to every {@link SlaBreachListener} bean, looked up when the breach happens. The plugin bean is needed
 * to build the engine, so it must not depend on beans that need the engine (a listener that uses the
 * {@code RuntimeService} would close a bean cycle); looking the beans up late avoids that. Every listener is called
 * even when an earlier one fails; the failures are thrown together so the breach job fails and is retried.
 */
final class BeanBreachListeners implements SlaBreachListener {

    private final ObjectProvider<SlaBreachListener> listeners;

    BeanBreachListeners(ObjectProvider<SlaBreachListener> listeners) {
        this.listeners = listeners;
    }

    @Override
    public void onBreach(SlaBreach breach) {
        SlaDeadlinesException failure = null;
        for (SlaBreachListener listener : (Iterable<SlaBreachListener>) listeners.orderedStream()::iterator) {
            SlaDeadlinesException failed = deliver(listener, breach);
            if (failure == null) {
                failure = failed;
            } else if (failed != null) {
                failure.addSuppressed(failed);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static SlaDeadlinesException deliver(SlaBreachListener listener, SlaBreach breach) {
        try {
            listener.onBreach(breach);
            return null;
        } catch (RuntimeException e) {
            return new SlaDeadlinesException(
                    "the breach listener bean " + listener.getClass().getName() + " failed for SLA '"
                            + breach.slaName() + "' of process instance " + breach.processInstanceId() + ": "
                            + e.getMessage(),
                    e);
        }
    }
}
