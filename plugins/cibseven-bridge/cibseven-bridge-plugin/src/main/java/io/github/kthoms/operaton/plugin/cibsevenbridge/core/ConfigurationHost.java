/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

/**
 * The Operaton configuration behind a CIB seven configuration class an extension instantiates or subclasses
 * ({@code StandaloneInMemProcessEngineConfiguration}, {@code SpringProcessEngineConfiguration}): a subclass of the
 * matching Operaton configuration, nested in the CIB seven class, that the engine is really built from. It forwards
 * Operaton's {@code init()} to the CIB seven object, so an {@code init()} the extension overrides runs, and the CIB
 * seven base {@code init()} comes back through {@link #initOperaton()}. As an {@link Adapter} it converts to the
 * CIB seven object it is bound to; unlike a facade it keeps the identity {@code equals} of the Operaton
 * configuration it is, there being no other object it stands for.
 */
public interface ConfigurationHost extends Adapter<org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl> {

    /**
     * Binds the CIB seven configuration this host serves; called once, by the CIB seven base constructor.
     *
     * @throws IllegalStateException if the host is bound already
     */
    void bindForeign(org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign);

    /** Runs Operaton's own {@code init()} of this configuration (the super implementation, not the forwarding one). */
    void initOperaton();

    /**
     * The bridge class this host serves (the nearest bridge-declared class of every configuration it binds): the
     * class whose fresh instance gives the values the unbacked-field check compares with.
     */
    Class<? extends org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl> hostedClass();
}
