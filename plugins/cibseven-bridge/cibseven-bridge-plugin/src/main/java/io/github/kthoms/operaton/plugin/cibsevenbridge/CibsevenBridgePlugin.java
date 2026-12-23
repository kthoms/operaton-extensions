/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.BridgeExpressionFactory;
import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.DelegateSwapParseListener;
import io.github.kthoms.operaton.plugin.cibsevenbridge.internal.DelegateSwapTransformListener;
import jakarta.el.ExpressionFactory;
import java.lang.reflect.Field;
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

/**
 * Runs CIB seven process engine plugins, delegates and listeners on an Operaton engine.
 *
 * <p>Add it to the engine's plugin list and give it the CIB seven plugins ({@link #setForeignPlugins}). At
 * {@code preInit} it registers the parse and transform listeners that swap CIB seven delegates in deployed processes
 * and cases, then runs each CIB seven plugin's {@code preInit} with the CIB seven view of the configuration; at
 * {@code postInit} it lets method expressions pass Operaton objects to CIB seven-typed parameters, then runs each
 * plugin's {@code postInit}; at {@code postProcessEngineBuild} each plugin gets the CIB seven view of the engine.
 *
 * <p>The plugin keeps no per-engine state: one instance may serve several engines.
 */
public class CibsevenBridgePlugin extends AbstractProcessEnginePlugin {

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
        List<BpmnParseListener> postParseListeners = configuration.getCustomPostBPMNParseListeners();
        if (postParseListeners == null) {
            postParseListeners = new ArrayList<>();
            configuration.setCustomPostBPMNParseListeners(postParseListeners);
        }
        postParseListeners.add(new DelegateSwapParseListener(configuration));
        List<CmmnTransformListener> postTransformListeners = configuration.getCustomPostCmmnTransformListeners();
        if (postTransformListeners == null) {
            postTransformListeners = new ArrayList<>();
            configuration.setCustomPostCmmnTransformListeners(postTransformListeners);
        }
        postTransformListeners.add(new DelegateSwapTransformListener(configuration));
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : foreignPlugins) {
            asOperaton(plugin).preInit(configuration);
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        installExpressionFactory(configuration);
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : foreignPlugins) {
            asOperaton(plugin).postInit(configuration);
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        for (org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin plugin : foreignPlugins) {
            asOperaton(plugin).postProcessEngineBuild(processEngine);
        }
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
