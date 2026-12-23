/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Calls made so far per anchor and path, per command context (one run of a job, so a retry counts from 1 again). One
 * instance belongs to a connection registry (and so to one plugin and engine); it is weak-keyed, so the entry of a
 * finished run goes with its command context. Thread-safe: every access is synchronized on the instance. Not API.
 */
public final class CallPasses {

    private final Map<CommandContext, Map<String, Integer>> passes = new WeakHashMap<>();

    /** Counts one more call of {@code anchor} and {@code path} in {@code commandContext} and returns the number, from 1. */
    synchronized int next(CommandContext commandContext, String anchor, String path) {
        return passes.computeIfAbsent(commandContext, c -> new HashMap<>())
                .merge(anchor + '\u0000' + path, 1, Integer::sum);
    }
}
