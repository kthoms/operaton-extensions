/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Hands a breach to every listener. Every listener is called even when an earlier one fails; the failures are thrown
 * together, so the engine fails the job, retries it and finally raises an incident.
 *
 * <p>A retry does not call a listener again that already succeeded for the same breach, so a counter or a log line is
 * not repeated because another listener is flaky. The record of what succeeded lives in this object (one per engine):
 * after a restart, or on another node, a retry calls every listener again, so delivery is at least once and a listener
 * has to be idempotent. The record is dropped when the job commits and is bounded (the least recently used breach is
 * forgotten first). Thread safe.
 */
public final class SlaDispatcher {

    private static final int MAX_TRACKED_BREACHES = 10_000;

    private final List<SlaBreachListener> listeners;
    private final boolean quiet;
    private final Map<String, Set<Integer>> delivered = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Set<Integer>> eldest) {
            return size() > MAX_TRACKED_BREACHES;
        }
    };

    /**
     * @param listeners the listeners, called in this order
     * @param quiet true when the plugin is disabled: a breach job that is due completes without calling anyone
     */
    public SlaDispatcher(List<SlaBreachListener> listeners, boolean quiet) {
        this.listeners = List.copyOf(listeners);
        this.quiet = quiet;
    }

    /** True when the plugin is disabled and breaches are not reported. */
    public boolean isQuiet() {
        return quiet;
    }

    /**
     * Delivers a breach.
     *
     * @throws SlaDeadlinesException if a listener failed; the other listeners were called nevertheless
     */
    public void dispatch(SlaBreach breach, CommandContext commandContext) {
        String key = breach.processInstanceId() + "|" + breach.scope() + "|" + breach.slaName() + "|" + breach.taskId();
        Set<Integer> done;
        synchronized (delivered) {
            done = delivered.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
        }
        SlaDeadlinesException failure = null;
        for (int i = 0; i < listeners.size(); i++) {
            if (done.contains(i)) {
                continue;
            }
            SlaBreachListener listener = listeners.get(i);
            try {
                listener.onBreach(breach);
                done.add(i);
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = new SlaDeadlinesException(
                            "a breach listener failed for SLA '" + breach.slaName() + "' of process instance "
                                    + breach.processInstanceId() + " ("
                                    + listener.getClass().getName() + "): "
                                    + e.getMessage(),
                            e);
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, context -> {
            synchronized (delivered) {
                delivered.remove(key);
            }
        });
    }
}
