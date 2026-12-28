/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

/**
 * The Operaton configuration behind a Fluxnova 7 configuration class an extension instantiates or subclasses
 * ({@code StandaloneInMemProcessEngineConfiguration}, {@code SpringProcessEngineConfiguration}): a subclass of the
 * matching Operaton configuration, nested in the Fluxnova 7 class, that the engine is really built from. It forwards
 * Operaton's {@code init()} to the Fluxnova 7 object, so an {@code init()} the extension overrides runs, and the
 * Fluxnova 7 base {@code init()} comes back through {@link #initOperaton()}. As an {@link Adapter} it converts to the
 * Fluxnova 7 object it is bound to; unlike a facade it keeps the identity {@code equals} of the Operaton
 * configuration it is, there being no other object it stands for.
 */
public interface ConfigurationHost
        extends Adapter<org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl> {

    /**
     * Binds the Fluxnova 7 configuration this host serves; called once, by the Fluxnova 7 base constructor.
     *
     * @throws IllegalStateException if the host is bound already
     */
    void bindForeign(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign);

    /** Runs Operaton's own {@code init()} of this configuration (the super implementation, not the forwarding one). */
    void initOperaton();

    /**
     * The bridge class this host serves (the nearest bridge-declared class of every configuration it binds): the
     * class whose fresh instance gives the values the unbacked-field check compares with.
     */
    Class<? extends org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl> hostedClass();
}
