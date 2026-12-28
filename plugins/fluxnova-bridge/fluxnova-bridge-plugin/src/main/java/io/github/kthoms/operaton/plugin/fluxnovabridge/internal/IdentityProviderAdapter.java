/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.util.Objects;
import java.util.function.Supplier;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.GroupQuery;
import org.operaton.bpm.engine.identity.NativeUserQuery;
import org.operaton.bpm.engine.identity.Tenant;
import org.operaton.bpm.engine.identity.TenantQuery;
import org.operaton.bpm.engine.identity.User;
import org.operaton.bpm.engine.identity.UserQuery;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * A Fluxnova 7 read-only identity provider (one session of it) as Operaton's. The lookups ({@code findUserById},
 * {@code findGroupById}, {@code findTenantById}, {@code checkPassword}) call the Fluxnova 7 provider and convert the
 * result. The queries are Operaton queries ({@link BridgeUserQuery}, {@link BridgeGroupQuery},
 * {@link BridgeTenantQuery}): Operaton builds and runs them as it runs its own, and each run copies every criterion,
 * the paging and the orderings into a query of the Fluxnova 7 provider that serves the running command and runs that
 * one. A query created outside a command (with Operaton's required-transaction executor, as Operaton's own provider
 * does) or inside one (without an executor) behaves alike.
 */
public final class IdentityProviderAdapter
        implements ReadOnlyIdentityProvider,
                Adapter<org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider> {

    private final org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider delegate;

    public IdentityProviderAdapter(org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider unwrap() {
        return delegate;
    }

    @Override
    public User findUserById(String userId) {
        return Bridge.toOperaton(foreign(() -> delegate.findUserById(userId)), User.class);
    }

    @Override
    public UserQuery createUserQuery() {
        return new BridgeUserQuery(Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
    }

    @Override
    public UserQuery createUserQuery(CommandContext commandContext) {
        return new BridgeUserQuery();
    }

    @Override
    public NativeUserQuery createNativeUserQuery() {
        return Bridge.toOperaton(foreign(delegate::createNativeUserQuery), NativeUserQuery.class);
    }

    @Override
    public boolean checkPassword(String userId, String password) {
        return foreign(() -> delegate.checkPassword(userId, password));
    }

    @Override
    public Group findGroupById(String groupId) {
        return Bridge.toOperaton(foreign(() -> delegate.findGroupById(groupId)), Group.class);
    }

    @Override
    public GroupQuery createGroupQuery() {
        return new BridgeGroupQuery(Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
    }

    @Override
    public GroupQuery createGroupQuery(CommandContext commandContext) {
        return new BridgeGroupQuery();
    }

    @Override
    public Tenant findTenantById(String tenantId) {
        return Bridge.toOperaton(foreign(() -> delegate.findTenantById(tenantId)), Tenant.class);
    }

    @Override
    public TenantQuery createTenantQuery() {
        return new BridgeTenantQuery(Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
    }

    @Override
    public TenantQuery createTenantQuery(CommandContext commandContext) {
        return new BridgeTenantQuery();
    }

    @Override
    public void flush() {
        foreign(() -> {
            delegate.flush();
            return null;
        });
    }

    @Override
    public void close() {
        foreign(() -> {
            delegate.close();
            return null;
        });
    }

    /** The Fluxnova 7 provider serving the command: the one an {@link IdentityProviderAdapter} adapts. */
    static org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider foreignProvider(
            CommandContext commandContext) {
        Objects.requireNonNull(commandContext, "a bridge identity query runs in a command: commandContext");
        ReadOnlyIdentityProvider provider = commandContext.getReadOnlyIdentityProvider();
        if (!(provider instanceof IdentityProviderAdapter adapter)) {
            throw new IllegalStateException("Fluxnova 7 bridge: a query of the Fluxnova 7 identity provider runs in a"
                    + " command whose read-only identity provider is "
                    + (provider == null ? "null" : provider.getClass().getName())
                    + ", not the Fluxnova 7 provider that created it");
        }
        return adapter.delegate;
    }

    /** Calls the Fluxnova 7 provider; its engine exceptions reach Operaton as their Operaton counterparts. */
    static <R> R foreign(Supplier<R> call) {
        try {
            return call.get();
        } catch (RuntimeException foreignError) {
            throw Exceptions.toOperaton(foreignError);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return "ReadOnlyIdentityProvider[" + delegate + "]";
    }
}
