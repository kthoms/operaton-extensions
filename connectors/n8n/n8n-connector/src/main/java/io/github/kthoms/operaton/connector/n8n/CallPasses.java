/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Counts the calls made so far per anchor and path, per command context (one run of a job, so a retry counts from
 * 1 again). Weak-keyed, so the entry of a finished run goes with its command context. One instance per registry (so per engine),
 * owned by it; thread-safe. Not API.
 */
public final class CallPasses {

    private final Map<CommandContext, Map<String, Integer>> passes = new WeakHashMap<>();

    CallPasses() {}

    /** The number of this call of {@code key} within the run of {@code commandContext}, starting at 1. */
    int next(CommandContext commandContext, String key) {
        synchronized (passes) {
            return passes.computeIfAbsent(commandContext, c -> new HashMap<>()).merge(key, 1, Integer::sum);
        }
    }
}
