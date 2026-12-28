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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The Fluxnova 7 view of an Operaton {@code CompositeProcessEnginePlugin} in the engine's plugin list (Operaton's Spring
 * Boot starter runs the plugin beans, the bridge plugin among them, as one composite): its plugins, with the bridge
 * plugin's Fluxnova 7 plugins in its place, so Fluxnova 7 code that searches the engine's plugins and the plugins of
 * each composite for its own (the reactor's {@code FluxnovaReactor.eventBus(engine)}) finds it, as in a Fluxnova 7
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
     * The plugins, unmodifiable, each converted, with the bridge plugin replaced by its Fluxnova 7 plugins: the list
     * Fluxnova 7 code would see if those plugins were beans of a Fluxnova 7 Spring Boot application, which runs its plugin
     * beans as one composite. A snapshot of the Operaton composite's list at the call; plugins are added with
     * {@link #addProcessEnginePlugins}.
     */
    @Override
    public List<ProcessEnginePlugin> getPlugins() {
        try {
            List<ProcessEnginePlugin> plugins = new ArrayList<>();
            for (org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : delegate.getPlugins()) {
                if (plugin instanceof FluxnovaBridgePlugin bridge) {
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
