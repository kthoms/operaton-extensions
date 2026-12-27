/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Adapted from connectors/stripe internal/CallPasses.java (same authors, Apache-2.0; extensions may not depend on
// each other, SCOPE-5).
package io.github.kthoms.operaton.connector.a2a.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Counts the messages sent so far per command context (one run of a job, so a retry counts from 1 again): per activity
 * (the plain case) and per anchor and path (a send in a receiving instance). Weak-keyed, so the entry of a finished
 * run goes with its command context. One instance per {@code A2aService} (so per engine), owned by it; thread-safe.
 * Not API.
 */
public final class MessagePasses {

    private final Map<CommandContext, Map<String, Integer>> passes = new WeakHashMap<>();

    /** The number of this send of {@code activityId} within the run of {@code commandContext}, starting at 1. */
    int nextOfActivity(CommandContext commandContext, String activityId) {
        return next(commandContext, "a\u0000" + activityId);
    }

    /** The number of this send of {@code anchor} and {@code path} within the run, starting at 1. */
    int nextOfPath(CommandContext commandContext, String anchor, String path) {
        return next(commandContext, "p\u0000" + anchor + '\u0000' + path);
    }

    private int next(CommandContext commandContext, String key) {
        synchronized (passes) {
            return passes.computeIfAbsent(commandContext, c -> new HashMap<>()).merge(key, 1, Integer::sum);
        }
    }
}
