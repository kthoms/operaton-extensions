/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.AuthenticatedUser;
import java.util.Optional;
import java.util.function.Supplier;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ProcessEngine;

/** Runs engine calls as the authenticated user of a gRPC call and always clears the thread afterwards. */
public final class AsUser {

    private AsUser() {}

    public static <T> T run(ProcessEngine engine, Optional<AuthenticatedUser> user, Supplier<T> action) {
        IdentityService identity = engine.getIdentityService();
        user.ifPresent(u -> identity.setAuthentication(u.userId(), u.groupIds(), u.tenantIds()));
        try {
            return action.get();
        } finally {
            identity.clearAuthentication();
        }
    }
}
