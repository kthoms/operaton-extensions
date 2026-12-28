/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.internal;

import static io.github.kthoms.operaton.plugin.cibsevenbridge.internal.IdentityProviderAdapter.foreign;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.util.List;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.impl.GroupQueryImpl;
import org.operaton.bpm.engine.impl.Page;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * An Operaton group query of a CIB seven identity provider: each run creates the provider's own group query, copies
 * every criterion, the paging and the orderings onto it and runs it ({@code executeList}, {@code executeCount}).
 */
public final class BridgeGroupQuery extends GroupQueryImpl {

    private static final long serialVersionUID = 1L;

    public BridgeGroupQuery() {
        super();
    }

    public BridgeGroupQuery(CommandExecutor commandExecutor) {
        super(commandExecutor);
    }

    @Override
    public long executeCount(CommandContext commandContext) {
        org.cibseven.bpm.engine.impl.AbstractQuery<?, ?> query = foreignQuery(commandContext);
        return foreign(() -> query.executeCount(BridgeQueries.foreignContext(commandContext)));
    }

    @Override
    public List<Group> executeList(CommandContext commandContext, Page page) {
        org.cibseven.bpm.engine.impl.AbstractQuery<?, ?> query = foreignQuery(commandContext);
        List<?> groups = foreign(
                () -> query.executeList(BridgeQueries.foreignContext(commandContext), BridgeQueries.page(page)));
        return Bridge.toOperaton(groups, List.class, Group.class);
    }

    private org.cibseven.bpm.engine.impl.AbstractQuery<?, ?> foreignQuery(CommandContext commandContext) {
        org.cibseven.bpm.engine.impl.identity.ReadOnlyIdentityProvider provider =
                IdentityProviderAdapter.foreignProvider(commandContext);
        return foreign(() -> {
            org.cibseven.bpm.engine.identity.GroupQuery query =
                    provider.createGroupQuery(BridgeQueries.foreignContext(commandContext));
            org.cibseven.bpm.engine.impl.AbstractQuery<?, ?> abstractQuery =
                    BridgeQueries.asAbstractQuery(query, "createGroupQuery(CommandContext)");
            if (id != null) {
                query.groupId(id);
            }
            if (ids != null) {
                query.groupIdIn(ids);
            }
            if (name != null) {
                query.groupName(name);
            }
            if (nameLike != null) {
                query.groupNameLike(nameLike);
            }
            if (type != null) {
                query.groupType(type);
            }
            if (userId != null) {
                query.groupMember(userId);
            }
            if (procDefId != null) {
                query.potentialStarter(procDefId);
            }
            if (tenantId != null) {
                query.memberOfTenant(tenantId);
            }
            BridgeQueries.copyPagingAndOrdering(this, abstractQuery);
            return abstractQuery;
        });
    }
}
