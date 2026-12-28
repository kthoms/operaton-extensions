/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.util.Objects;
import org.operaton.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.operaton.bpm.engine.impl.interceptor.Session;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;

/**
 * The identity provider session factory a Fluxnova 7 plugin installs ({@code setIdentityProviderSessionFactory}), as
 * Operaton's: its session type is Operaton's {@link ReadOnlyIdentityProvider} (the key Operaton opens the provider
 * by), and every session it opens is a {@link IdentityProviderAdapter} over the Fluxnova 7 provider. A Fluxnova 7
 * session type that is not a read-only identity provider, a writable one (not implemented), or a session that is
 * not one, fails loudly: Operaton would
 * otherwise cast it to its provider type in a later command.
 */
public final class IdentityProviderSessionFactory
        implements SessionFactory, Adapter<org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory> {

    private static final String WRITABLE_IDENTITY_PROVIDER =
            "org.finos.fluxnova.bpm.engine.impl.identity.WritableIdentityProvider";

    private final org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory delegate;

    public IdentityProviderSessionFactory(org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory unwrap() {
        return delegate;
    }

    @Override
    public Class<?> getSessionType() {
        Class<?> foreignType;
        try {
            foreignType = delegate.getSessionType();
        } catch (RuntimeException foreignError) {
            throw Exceptions.toOperaton(foreignError);
        }
        if (foreignType == null
                || !org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider.class.isAssignableFrom(
                        foreignType)) {
            throw new IllegalStateException("Fluxnova 7 bridge: the identity provider session factory " + delegate
                    + " declares the session type " + (foreignType == null ? "null" : foreignType.getName())
                    + ", not a Fluxnova 7 ReadOnlyIdentityProvider");
        }
        if (isWritableIdentityProvider(foreignType)) {
            throw new UnsupportedOperationException(
                    "not implemented in the Fluxnova 7 bridge: writable identity providers (" + foreignType.getName()
                            + ")");
        }
        return ReadOnlyIdentityProvider.class;
    }

    /**
     * Whether the type is, or implements, Fluxnova 7's {@code WritableIdentityProvider}. The bridge does not provide that
     * type, so it is matched by name; a provider that implements it was compiled against the real Fluxnova 7 engine.
     */
    private static boolean isWritableIdentityProvider(Class<?> type) {
        if (type == null) {
            return false;
        }
        if (WRITABLE_IDENTITY_PROVIDER.equals(type.getName())) {
            return true;
        }
        for (Class<?> parent : type.getInterfaces()) {
            if (isWritableIdentityProvider(parent)) {
                return true;
            }
        }
        return isWritableIdentityProvider(type.getSuperclass());
    }

    @Override
    public Session openSession() {
        org.finos.fluxnova.bpm.engine.impl.interceptor.Session session;
        try {
            session = delegate.openSession();
        } catch (RuntimeException foreignError) {
            throw Exceptions.toOperaton(foreignError);
        }
        if (!(session instanceof org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider provider)) {
            throw new IllegalStateException("Fluxnova 7 bridge: the identity provider session factory " + delegate
                    + " opened "
                    + (session == null ? "null" : session.getClass().getName())
                    + ", not a Fluxnova 7 ReadOnlyIdentityProvider");
        }
        return new IdentityProviderAdapter(provider);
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
        return "SessionFactory[" + delegate + "]";
    }
}
