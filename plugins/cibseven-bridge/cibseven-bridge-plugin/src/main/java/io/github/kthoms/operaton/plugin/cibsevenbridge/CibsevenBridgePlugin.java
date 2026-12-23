/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.BridgeExpressionFactory;
import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.EngineWiring;
import jakarta.el.ExpressionFactory;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cmmn.transformer.CmmnTransformListener;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.impl.el.JuelExpressionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs CIB seven process engine plugins, delegates and listeners on an Operaton engine.
 *
 * <p>Add it to the engine's plugin list and give it the CIB seven plugins ({@link #setForeignPlugins}). At
 * {@code preInit} it registers the parse and transform listeners that swap CIB seven delegates in deployed processes
 * and cases, then runs each CIB seven plugin's {@code preInit} with the CIB seven view of the configuration; at
 * {@code postInit} it lets method expressions pass Operaton objects to CIB seven-typed parameters, registers the CIB
 * seven connectors in Operaton's connector registry (with the bridge's connect module on the class path), then runs each
 * plugin's {@code postInit}; at {@code postProcessEngineBuild} each plugin gets the CIB seven view of the engine.
 *
 * <p>The plugin instance keeps no per-engine state: one instance may serve several engines, and several instances
 * on one engine install the swap once and run each CIB seven plugin once ({@link EngineWiring}).
 */
public class CibsevenBridgePlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(CibsevenBridgePlugin.class);

    private static final String FOREIGN_CONNECTORS_CLASS =
            "io.github.kthoms.operaton.plugin.cibsevenbridge.connect.ForeignConnectors";

    private final List<org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin> foreignPlugins = new ArrayList<>();

    /** The CIB seven plugins, in the order they run; a plugin listed twice (the same object) runs once. */
    public void setForeignPlugins(List<org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin> plugins) {
        Objects.requireNonNull(plugins, "plugins");
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        List<org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin> distinct = new ArrayList<>();
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : plugins) {
            Objects.requireNonNull(plugin, "a CIB seven plugin in the list is null");
            if (seen.put(plugin, Boolean.TRUE) == null) {
                distinct.add(plugin);
            }
        }
        foreignPlugins.clear();
        foreignPlugins.addAll(distinct);
    }

    /** The CIB seven plugins, de-duplicated, in the order they run. */
    public List<org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin> getForeignPlugins() {
        return List.copyOf(foreignPlugins);
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        Bridge.ensureRegistered();
        boolean[] created = new boolean[1];
        EngineWiring wiring = EngineWiring.forConfiguration(configuration, created);
        if (created[0]) {
            postParseListeners(configuration).add(wiring.parseListener());
            postTransformListeners(configuration).add(wiring.transformListener());
        }
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : foreignPlugins) {
            if (wiring.firstRun(EngineWiring.Phase.PRE_INIT, plugin)) {
                asOperaton(plugin).preInit(configuration);
                keepSwapListeners(configuration, wiring, plugin);
            }
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        installExpressionFactory(configuration);
        // after every plugin's preInit (Operaton's connect plugin reloads the registry there), before the engine is
        // built: a job or process instance the new engine runs at once finds the CIB seven connectors
        registerForeignConnectors();
        EngineWiring wiring = EngineWiring.installedOn(configuration);
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : foreignPlugins) {
            if (wiring.firstRun(EngineWiring.Phase.POST_INIT, plugin)) {
                asOperaton(plugin).postInit(configuration);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        EngineWiring wiring = EngineWiring.installedOn(
                (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration());
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : foreignPlugins) {
            if (wiring.firstRun(EngineWiring.Phase.POST_PROCESS_ENGINE_BUILD, plugin)) {
                asOperaton(plugin).postProcessEngineBuild(processEngine);
            }
        }
    }

    /**
     * Registers the CIB seven connectors in Operaton's connector registry when the bridge's connect module is on the
     * class path ({@code ForeignConnectors.registerAll()}, repeatable). The module is optional, so it is called by
     * reflection: the core module does not depend on it.
     */
    private static void registerForeignConnectors() {
        Class<?> helper;
        try {
            helper = Class.forName(FOREIGN_CONNECTORS_CLASS);
        } catch (ClassNotFoundException absent) {
            // the connect module is an optional add-on: without it there are no CIB seven connectors to register
            return;
        }
        try {
            helper.getMethod("registerAll").invoke(null);
        } catch (InvocationTargetException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new ProcessEngineException("CIB seven bridge: registering the CIB seven connectors failed", cause);
        } catch (ReflectiveOperationException broken) {
            throw new ProcessEngineException(
                    "CIB seven bridge: cannot call " + FOREIGN_CONNECTORS_CLASS + ".registerAll()", broken);
        }
    }

    private static List<BpmnParseListener> postParseListeners(ProcessEngineConfigurationImpl configuration) {
        List<BpmnParseListener> listeners = configuration.getCustomPostBPMNParseListeners();
        if (listeners == null) {
            listeners = new ArrayList<>();
            configuration.setCustomPostBPMNParseListeners(listeners);
        }
        return listeners;
    }

    private static List<CmmnTransformListener> postTransformListeners(ProcessEngineConfigurationImpl configuration) {
        List<CmmnTransformListener> listeners = configuration.getCustomPostCmmnTransformListeners();
        if (listeners == null) {
            listeners = new ArrayList<>();
            configuration.setCustomPostCmmnTransformListeners(listeners);
        }
        return listeners;
    }

    /**
     * A CIB seven plugin may replace the custom post parse or transform listener list (CIB seven allows it, and an
     * extension setting a fresh list is common). The bridge's swap listeners are then appended to the new list, at the
     * end like any custom post listener added after it, and a warning names the plugin: refusing the engine would
     * reject an extension that works on CIB seven, while running without the swap would leave every CIB seven delegate
     * failing at run time.
     */
    private static void keepSwapListeners(
            ProcessEngineConfigurationImpl configuration,
            EngineWiring wiring,
            org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin) {
        List<BpmnParseListener> parseListeners = postParseListeners(configuration);
        if (!containsSame(parseListeners, wiring.parseListener())) {
            LOG.warn(
                    "CIB seven bridge: plugin {} replaced the custom post BPMN parse listeners; the bridge's delegate"
                            + " swap listener was added to the new list",
                    plugin);
            parseListeners.add(wiring.parseListener());
        }
        List<CmmnTransformListener> transformListeners = postTransformListeners(configuration);
        if (!containsSame(transformListeners, wiring.transformListener())) {
            LOG.warn(
                    "CIB seven bridge: plugin {} replaced the custom post CMMN transform listeners; the bridge's"
                            + " delegate swap listener was added to the new list",
                    plugin);
            transformListeners.add(wiring.transformListener());
        }
    }

    private static boolean containsSame(List<?> list, Object element) {
        for (Object candidate : list) {
            if (candidate == element) {
                return true;
            }
        }
        return false;
    }

    /** The plugin's reverse adapter: converts the arguments to CIB seven views and the exceptions back to Operaton. */
    private static ProcessEnginePlugin asOperaton(org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin) {
        return Bridge.toOperaton(plugin, ProcessEnginePlugin.class);
    }

    /**
     * Wraps the expression manager's factory in a {@link BridgeExpressionFactory}. The current factory is read from
     * {@code JuelExpressionManager}'s protected {@code expressionFactory} field (it has no getter; a factory set by the
     * user or another plugin is kept), once per engine: a factory that is already a bridge factory stays.
     */
    private static void installExpressionFactory(ProcessEngineConfigurationImpl configuration) {
        ExpressionManager expressionManager = configuration.getExpressionManager();
        if (!(expressionManager instanceof JuelExpressionManager juel)) {
            throw new ProcessEngineException(
                    "CIB seven bridge: method expressions on CIB seven beans need a JuelExpressionManager, found "
                            + (expressionManager == null
                                    ? "null"
                                    : expressionManager.getClass().getName()));
        }
        ExpressionFactory current = currentFactory(juel);
        if (!(current instanceof BridgeExpressionFactory)) {
            juel.setExpressionFactory(new BridgeExpressionFactory(current));
        }
    }

    private static ExpressionFactory currentFactory(JuelExpressionManager expressionManager) {
        ExpressionFactory factory;
        try {
            Field field = JuelExpressionManager.class.getDeclaredField("expressionFactory");
            field.setAccessible(true);
            factory = (ExpressionFactory) field.get(expressionManager);
        } catch (ReflectiveOperationException | RuntimeException notReadable) {
            throw new ProcessEngineException(
                    "CIB seven bridge: cannot read the expression factory of "
                            + expressionManager.getClass().getName() + " (JuelExpressionManager.expressionFactory)",
                    notReadable);
        }
        if (factory == null) {
            throw new ProcessEngineException(
                    "CIB seven bridge: the JuelExpressionManager of this engine has no expression factory");
        }
        return factory;
    }

    @Override
    public String toString() {
        return "CibsevenBridgePlugin" + foreignPlugins;
    }
}
