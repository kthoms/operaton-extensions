/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Counts the calls per business key and always fails: the engine call of an inbound entry that never succeeds. */
public class CountingFailingDelegate implements JavaDelegate {

    private static final Map<String, AtomicInteger> CALLS = new ConcurrentHashMap<>();

    public static int calls(String businessKey) {
        AtomicInteger calls = CALLS.get(businessKey);
        return calls == null ? 0 : calls.get();
    }

    @Override
    public void execute(DelegateExecution execution) {
        CALLS.computeIfAbsent(execution.getProcessBusinessKey(), k -> new AtomicInteger())
                .incrementAndGet();
        throw new IllegalStateException("never succeeds");
    }
}
