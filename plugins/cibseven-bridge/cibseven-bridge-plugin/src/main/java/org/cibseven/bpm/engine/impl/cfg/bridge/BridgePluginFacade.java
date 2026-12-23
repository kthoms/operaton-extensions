// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.cfg.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The CIB seven view of the bridge plugin in the engine's plugin list ({@code getProcessEnginePlugins()} of the CIB
 * seven configuration): a composite of the CIB seven plugins the bridge runs, as CIB seven code that looks for its
 * own plugin in the engine's plugins expects (the reactor's {@code CamundaReactor.eventBus(engine)} searches the
 * plugins and the plugins of each {@code CompositeProcessEnginePlugin}). The plugins are read-only here: they are
 * configured on the bridge plugin ({@code CibsevenBridgePlugin#setForeignPlugins}, or as beans with the starter).
 */
public final class BridgePluginFacade extends CompositeProcessEnginePlugin implements Adapter<CibsevenBridgePlugin> {

    private final CibsevenBridgePlugin delegate;

    public BridgePluginFacade(CibsevenBridgePlugin delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public CibsevenBridgePlugin unwrap() {
        return delegate;
    }

    /** The CIB seven plugins the bridge runs, in their order (unmodifiable). */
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
        return new UnsupportedOperationException("the CIB seven plugins of the bridge are configured on the bridge"
                + " plugin (CibsevenBridgePlugin.setForeignPlugins, or as beans with the starter), not added to it"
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
