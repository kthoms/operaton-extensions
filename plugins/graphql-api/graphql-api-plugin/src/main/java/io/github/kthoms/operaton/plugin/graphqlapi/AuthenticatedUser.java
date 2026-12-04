/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.Tenant;

/**
 * The identity a GraphQL operation runs as. Every engine call of the operation is made with this user,
 * its groups and its tenants set on the engine's {@code IdentityService}, so the engine's authorization
 * and tenant checks decide what the operation may see and do.
 */
public record AuthenticatedUser(String userId, List<String> groupIds, List<String> tenantIds) {

    public AuthenticatedUser {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        groupIds = List.copyOf(Objects.requireNonNull(groupIds, "groupIds"));
        tenantIds = List.copyOf(Objects.requireNonNull(tenantIds, "tenantIds"));
    }

    /**
     * Resolves the groups and tenants of an already authenticated user from the engine's identity
     * provider. The caller is responsible for having authenticated {@code userId}.
     */
    public static AuthenticatedUser forUser(ProcessEngine engine, String userId) {
        List<String> groups =
                engine.getIdentityService().createGroupQuery().groupMember(userId).unlimitedList().stream()
                        .map(Group::getId)
                        .toList();
        List<String> tenants =
                engine.getIdentityService().createTenantQuery().userMember(userId).unlimitedList().stream()
                        .map(Tenant::getId)
                        .toList();
        return new AuthenticatedUser(userId, groups, tenants);
    }
}
