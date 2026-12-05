/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import java.util.function.Supplier;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * The one way the plugin reads the engine: every read that selects instances or builds a document
 * runs with the engine's authorization and tenant checks switched off for its duration, so what is
 * archived never depends on who triggered it (an authenticated user calling {@code sweep()} or
 * {@code archiveNow}, a user executing a batch job by hand, or the job executor). The entry points
 * are gated instead, by {@link #requireArchivePermission}. Stateless.
 */
public final class HistoryReads {

    private HistoryReads() {}

    /**
     * Fails unless the current authentication may archive: the same permission as creating any
     * batch ({@code CREATE} on {@code BATCH}), or membership of {@code operaton-admin}. Without an
     * authentication, or with authorization off, everything is allowed, as for the engine's own
     * commands. Call it before {@link #unrestricted}, while the caller's checks are still on.
     *
     * @param commandContext the running command
     */
    public static void requireArchivePermission(CommandContext commandContext) {
        commandContext
                .getProcessEngineConfiguration()
                .getCommandCheckers()
                .forEach(checker -> checker.checkCreateBatch(Permissions.CREATE));
    }

    /**
     * Runs engine reads without authorization and tenant checks, then restores the checks to the
     * state they had (a caller that had switched them off keeps them off).
     *
     * @param commandContext the running command; the engine's services reuse it for nested queries
     * @param reads the reads
     * @param <T> the result type
     * @return the result of the reads
     */
    public static <T> T unrestricted(CommandContext commandContext, Supplier<T> reads) {
        boolean authorization = commandContext.isAuthorizationCheckEnabled();
        boolean tenant = commandContext.isTenantCheckEnabled();
        commandContext.disableAuthorizationCheck();
        commandContext.disableTenantCheck();
        try {
            return reads.get();
        } finally {
            if (authorization) {
                commandContext.enableAuthorizationCheck();
            }
            if (tenant) {
                commandContext.enableTenantCheck();
            }
        }
    }
}
