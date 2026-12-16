/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import org.operaton.bpm.engine.impl.interceptor.Session;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;

/**
 * Registered as a custom session factory of the engine, so that {@code secret(...)} finds this engine's resolver
 * through the running command ({@code Context.getCommandContext().getSession(SecretsSession.class)}) without any
 * static state, and every engine of a JVM uses its own plugin instance. Thread-safe (immutable).
 */
public final class SecretsSessionFactory implements SessionFactory {

    private final SecretResolver resolver;

    /**
     * Creates the factory.
     *
     * @param resolver the plugin's resolver
     */
    public SecretsSessionFactory(SecretResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public Class<?> getSessionType() {
        return SecretsSession.class;
    }

    @Override
    public Session openSession() {
        return new SecretsSession(resolver);
    }
}
