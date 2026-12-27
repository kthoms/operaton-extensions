/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import static io.github.kthoms.operaton.plugin.fluxnovabridge.internal.IdentityProviderAdapter.foreign;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.List;
import org.operaton.bpm.engine.identity.Tenant;
import org.operaton.bpm.engine.impl.Page;
import org.operaton.bpm.engine.impl.TenantQueryImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * An Operaton tenant query of a Fluxnova 7 identity provider: each run creates the provider's own tenant query, copies
 * every criterion, the paging and the orderings onto it and runs it ({@code executeList}, {@code executeCount}).
 */
public final class BridgeTenantQuery extends TenantQueryImpl {

    private static final long serialVersionUID = 1L;

    public BridgeTenantQuery() {
        super();
    }

    public BridgeTenantQuery(CommandExecutor commandExecutor) {
        super(commandExecutor);
    }

    @Override
    public long executeCount(CommandContext commandContext) {
        org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> query = foreignQuery(commandContext);
        return foreign(() -> query.executeCount(BridgeQueries.foreignContext(commandContext)));
    }

    @Override
    public List<Tenant> executeList(CommandContext commandContext, Page page) {
        org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> query = foreignQuery(commandContext);
        List<?> tenants = foreign(
                () -> query.executeList(BridgeQueries.foreignContext(commandContext), BridgeQueries.page(page)));
        return Bridge.toOperaton(tenants, List.class, Tenant.class);
    }

    private org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> foreignQuery(CommandContext commandContext) {
        org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider provider =
                IdentityProviderAdapter.foreignProvider(commandContext);
        return foreign(() -> {
            org.finos.fluxnova.bpm.engine.identity.TenantQuery query =
                    provider.createTenantQuery(BridgeQueries.foreignContext(commandContext));
            org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> abstractQuery =
                    BridgeQueries.asAbstractQuery(query, "createTenantQuery(CommandContext)");
            if (id != null) {
                query.tenantId(id);
            }
            if (ids != null) {
                query.tenantIdIn(ids);
            }
            if (name != null) {
                query.tenantName(name);
            }
            if (nameLike != null) {
                query.tenantNameLike(nameLike);
            }
            if (userId != null) {
                query.userMember(userId);
            }
            if (groupId != null) {
                query.groupMember(groupId);
            }
            if (includingGroups) {
                query.includingGroupsOfUser(true);
            }
            BridgeQueries.copyPagingAndOrdering(this, abstractQuery);
            return abstractQuery;
        });
    }
}
