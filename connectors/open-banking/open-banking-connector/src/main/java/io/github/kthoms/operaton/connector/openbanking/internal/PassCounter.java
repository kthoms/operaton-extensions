/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Counts the provider calls with the same anchor and path per command context (one run of a job, so a retry counts
 * from 1 again). Owned by the {@code OpenBankingRegistry} of an engine, so no state is shared between engines or
 * tests; weak-keyed, so the counts of a finished run go with its command context. Not API.
 *
 * <p>Thread-safe: every access is guarded by the instance.
 */
public final class PassCounter {

    private final Map<CommandContext, Map<String, Integer>> passes = new WeakHashMap<>();

    /**
     * The number of this call within the run of the job, 1 for the first.
     *
     * @param key anchor and structural path of the call
     */
    int next(CommandContext commandContext, String key) {
        synchronized (this) {
            return passes.computeIfAbsent(commandContext, c -> new HashMap<>()).merge(key, 1, Integer::sum);
        }
    }
}
