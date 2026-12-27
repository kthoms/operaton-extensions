/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import static io.github.kthoms.operaton.plugin.fluxnovabridge.internal.IdentityProviderAdapter.foreign;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.List;
import org.operaton.bpm.engine.identity.User;
import org.operaton.bpm.engine.impl.Page;
import org.operaton.bpm.engine.impl.UserQueryImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * An Operaton user query of a Fluxnova 7 identity provider: each run creates the provider's own user query, copies
 * every criterion, the paging and the orderings onto it and runs it ({@code executeList}, {@code executeCount}).
 */
public final class BridgeUserQuery extends UserQueryImpl {

    private static final long serialVersionUID = 1L;

    public BridgeUserQuery() {
        super();
    }

    public BridgeUserQuery(CommandExecutor commandExecutor) {
        super(commandExecutor);
    }

    @Override
    public long executeCount(CommandContext commandContext) {
        org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> query = foreignQuery(commandContext);
        return foreign(() -> query.executeCount(BridgeQueries.foreignContext(commandContext)));
    }

    @Override
    public List<User> executeList(CommandContext commandContext, Page page) {
        org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> query = foreignQuery(commandContext);
        List<?> users = foreign(
                () -> query.executeList(BridgeQueries.foreignContext(commandContext), BridgeQueries.page(page)));
        return Bridge.toOperaton(users, List.class, User.class);
    }

    private org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> foreignQuery(CommandContext commandContext) {
        org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider provider =
                IdentityProviderAdapter.foreignProvider(commandContext);
        return foreign(() -> {
            org.finos.fluxnova.bpm.engine.identity.UserQuery query =
                    provider.createUserQuery(BridgeQueries.foreignContext(commandContext));
            org.finos.fluxnova.bpm.engine.impl.AbstractQuery<?, ?> abstractQuery =
                    BridgeQueries.asAbstractQuery(query, "createUserQuery(CommandContext)");
            if (id != null) {
                query.userId(id);
            }
            if (ids != null) {
                query.userIdIn(ids);
            }
            if (firstName != null) {
                query.userFirstName(firstName);
            }
            if (firstNameLike != null) {
                query.userFirstNameLike(firstNameLike);
            }
            if (lastName != null) {
                query.userLastName(lastName);
            }
            if (lastNameLike != null) {
                query.userLastNameLike(lastNameLike);
            }
            if (email != null) {
                query.userEmail(email);
            }
            if (emailLike != null) {
                query.userEmailLike(emailLike);
            }
            if (groupId != null) {
                query.memberOfGroup(groupId);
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
