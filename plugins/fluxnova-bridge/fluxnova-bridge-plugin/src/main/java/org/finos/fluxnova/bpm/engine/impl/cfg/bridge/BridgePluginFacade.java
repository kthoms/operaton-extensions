// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.cfg.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The Fluxnova 7 view of the bridge plugin in the engine's plugin list ({@code getProcessEnginePlugins()} of the
 * Fluxnova 7 configuration): a composite of the Fluxnova 7 plugins the bridge runs, as Fluxnova 7 code that looks for its
 * own plugin in the engine's plugins expects (the reactor's {@code FluxnovaReactor.eventBus(engine)} searches the
 * plugins and the plugins of each {@code CompositeProcessEnginePlugin}). The plugins are read-only here: they are
 * configured on the bridge plugin ({@code FluxnovaBridgePlugin#setForeignPlugins}, or as beans with the starter).
 */
public final class BridgePluginFacade extends CompositeProcessEnginePlugin implements Adapter<FluxnovaBridgePlugin> {

    private final FluxnovaBridgePlugin delegate;

    public BridgePluginFacade(FluxnovaBridgePlugin delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public FluxnovaBridgePlugin unwrap() {
        return delegate;
    }

    /** The Fluxnova 7 plugins the bridge runs, in their order (unmodifiable). */
    @Override
    public List<ProcessEnginePlugin> getPlugins() {
        return Collections.unmodifiableList(delegate.getForeignPlugins());
    }

    @Override
    public CompositeProcessEnginePlugin addProcessEnginePlugin(
            ProcessEnginePlugin plugin, ProcessEnginePlugin... additionalPlugins) {
        throw readOnly();
    }

    @Override
    public CompositeProcessEnginePlugin addProcessEnginePlugins(Collection<ProcessEnginePlugin> plugins) {
        throw readOnly();
    }

    private static UnsupportedOperationException readOnly() {
        return new UnsupportedOperationException("the Fluxnova 7 plugins of the bridge are configured on the bridge"
                + " plugin (FluxnovaBridgePlugin.setForeignPlugins, or as beans with the starter), not added to it"
                + " through the engine's plugin list");
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
        try {
            delegate.preInit(Bridge.toOperaton(
                    processEngineConfiguration, org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
        try {
            delegate.postInit(Bridge.toOperaton(
                    processEngineConfiguration, org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        try {
            delegate.postProcessEngineBuild(
                    Bridge.toOperaton(processEngine, org.operaton.bpm.engine.ProcessEngine.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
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
        return delegate.toString();
    }
}
