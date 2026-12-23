// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.cfg.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The CIB seven view of an Operaton {@code CompositeProcessEnginePlugin} in the engine's plugin list (Operaton's Spring
 * Boot starter runs the plugin beans, the bridge plugin among them, as one composite): its plugins, with the bridge
 * plugin's CIB seven plugins in its place, so CIB seven code that searches the engine's plugins and the plugins of
 * each composite for its own (the reactor's {@code CamundaReactor.eventBus(engine)}) finds it, as in a CIB seven
 * Spring Boot application. Adding a plugin adds it to the Operaton composite.
 */
public final class CompositeProcessEnginePluginFacade extends CompositeProcessEnginePlugin
        implements Adapter<org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin> {

    private final org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin delegate;

    public CompositeProcessEnginePluginFacade(org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin unwrap() {
        return delegate;
    }

    /**
     * The plugins, unmodifiable, each converted, with the bridge plugin replaced by its CIB seven plugins: the list CIB
     * seven code would see if those plugins were beans of a CIB seven Spring Boot application, which runs its plugin
     * beans as one composite. A snapshot of the Operaton composite's list at the call; plugins are added with
     * {@link #addProcessEnginePlugins}.
     */
    @Override
    public List<ProcessEnginePlugin> getPlugins() {
        try {
            List<ProcessEnginePlugin> plugins = new ArrayList<>();
            for (org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : delegate.getPlugins()) {
                if (plugin instanceof CibsevenBridgePlugin bridge) {
                    plugins.addAll(bridge.getForeignPlugins());
                } else {
                    plugins.add(Bridge.toForeign(plugin, ProcessEnginePlugin.class));
                }
            }
            return Collections.unmodifiableList(plugins);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public CompositeProcessEnginePlugin addProcessEnginePlugin(
            ProcessEnginePlugin plugin, ProcessEnginePlugin... additionalPlugins) {
        List<ProcessEnginePlugin> all = new ArrayList<>();
        all.add(plugin);
        all.addAll(Arrays.asList(additionalPlugins));
        return addProcessEnginePlugins(all);
    }

    @Override
    public CompositeProcessEnginePlugin addProcessEnginePlugins(Collection<ProcessEnginePlugin> plugins) {
        try {
            List<org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin> operaton = new ArrayList<>(plugins.size());
            for (ProcessEnginePlugin plugin : plugins) {
                operaton.add(Bridge.toOperaton(
                        Objects.requireNonNull(plugin, "plugin"),
                        org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin.class));
            }
            delegate.addProcessEnginePlugins(operaton);
            return this;
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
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
