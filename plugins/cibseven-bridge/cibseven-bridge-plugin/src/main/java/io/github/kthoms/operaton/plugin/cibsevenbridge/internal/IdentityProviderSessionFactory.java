/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.internal;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import java.util.Objects;
import org.operaton.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.operaton.bpm.engine.impl.interceptor.Session;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;

/**
 * The identity provider session factory a CIB seven plugin installs ({@code setIdentityProviderSessionFactory}), as
 * Operaton's: its session type is Operaton's {@link ReadOnlyIdentityProvider} (the key Operaton opens the provider
 * by), and every session it opens is a {@link IdentityProviderAdapter} over the CIB seven provider. A CIB seven
 * session type that is not a read-only identity provider, or a session that is not one, fails loudly: Operaton would
 * otherwise cast it to its provider type in a later command.
 */
public final class IdentityProviderSessionFactory
        implements SessionFactory, Adapter<org.cibseven.bpm.engine.impl.interceptor.SessionFactory> {

    private final org.cibseven.bpm.engine.impl.interceptor.SessionFactory delegate;

    public IdentityProviderSessionFactory(org.cibseven.bpm.engine.impl.interceptor.SessionFactory delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.cibseven.bpm.engine.impl.interceptor.SessionFactory unwrap() {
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
                || !org.cibseven.bpm.engine.impl.identity.ReadOnlyIdentityProvider.class.isAssignableFrom(
                        foreignType)) {
            throw new IllegalStateException("CIB seven bridge: the identity provider session factory " + delegate
                    + " declares the session type " + (foreignType == null ? "null" : foreignType.getName())
                    + ", not a CIB seven ReadOnlyIdentityProvider");
        }
        return ReadOnlyIdentityProvider.class;
    }

    @Override
    public Session openSession() {
        org.cibseven.bpm.engine.impl.interceptor.Session session;
        try {
            session = delegate.openSession();
        } catch (RuntimeException foreignError) {
            throw Exceptions.toOperaton(foreignError);
        }
        if (!(session instanceof org.cibseven.bpm.engine.impl.identity.ReadOnlyIdentityProvider provider)) {
            throw new IllegalStateException("CIB seven bridge: the identity provider session factory " + delegate
                    + " opened "
                    + (session == null ? "null" : session.getClass().getName())
                    + ", not a CIB seven ReadOnlyIdentityProvider");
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
