/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.repository.ProcessDefinition;

/**
 * The only class of the plugin that touches Operaton internals besides the plugin class (CODE-10): it registers the
 * expression function {@code flag} and, when the function runs, finds the engine, the plugin instance of that engine
 * and the execution.
 *
 * <p>A JUEL function is a {@code static} method, so it cannot hold the evaluator of one engine. It asks the engine
 * configuration that the engine puts on the thread while a command runs ({@code Context}) for its plugin list, finds
 * the {@link FeatureFlagsPlugin} in it (looking into {@code CompositeProcessEnginePlugin}s, which is how the Spring
 * Boot starter registers plugin beans) and uses the evaluator that plugin instance holds. There is no static state:
 * an engine never sees the evaluator of another, and a closed engine takes its evaluator with it. The scan of the
 * short plugin list on each evaluation is deliberate; nothing is cached.
 */
public final class EngineBinding {

    /** Name of the expression function: {@code ${flag('key', default)}}. */
    public static final String FUNCTION_NAME = "flag";

    private static final String PREFIX = "feature-flags: ";

    private EngineBinding() {}

    /**
     * Registers {@code flag} in the expression manager of {@code configuration}. Call it in {@code postInit}: the
     * engine creates its expression manager in {@code init()}, between {@code preInit} and {@code postInit}.
     *
     * @throws IllegalStateException without an expression manager, or when the plugin is registered more than once
     *     in the configuration
     */
    static void install(ProcessEngineConfigurationImpl configuration) {
        ExpressionManager expressionManager = configuration.getExpressionManager();
        if (expressionManager == null) {
            throw new IllegalStateException(PREFIX + "the engine has no expression manager to register flag() in");
        }
        List<FeatureFlagsPlugin> found = new ArrayList<>();
        collect(configuration.getProcessEnginePlugins(), found);
        if (found.size() > 1) {
            throw new IllegalStateException(PREFIX + "the plugin is registered " + found.size()
                    + " times in one engine configuration; one registration serves the engine");
        }
        Method function;
        try {
            function = EngineBinding.class.getMethod(FUNCTION_NAME, String.class, Object.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(PREFIX + "the function method " + FUNCTION_NAME + " is missing", e);
        }
        expressionManager.addFunction(FUNCTION_NAME, function);
    }

    /**
     * The expression function {@code flag(key, default)}.
     *
     * @throws IllegalStateException outside an engine command, or in an engine without the plugin
     */
    public static Object flag(String key, Object defaultValue) {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException noActiveCommand) {
            // Operaton 2.2+ throws outside a command where 2.0 and 2.1 return null: one message for all minors
            throw outsideCommand(key, noActiveCommand);
        }
        if (configuration == null) {
            throw outsideCommand(key, null);
        }
        List<FeatureFlagsPlugin> found = new ArrayList<>();
        collect(configuration.getProcessEnginePlugins(), found);
        if (found.isEmpty()) {
            throw new IllegalStateException(
                    PREFIX + "flag('" + key + "', ...) was evaluated in an engine that has no FeatureFlagsPlugin");
        }
        ExecutionEntity execution = currentExecution();
        return found.get(0).evaluator().evaluate(key, defaultValue, execution, processDefinitionKey(execution));
    }

    private static IllegalStateException outsideCommand(String key, Throwable cause) {
        return new IllegalStateException(
                PREFIX + "flag('" + key + "', ...) was evaluated outside of an engine command", cause);
    }

    private static void collect(List<ProcessEnginePlugin> plugins, List<FeatureFlagsPlugin> into) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof FeatureFlagsPlugin flags) {
                into.add(flags);
            } else if (plugin instanceof CompositeProcessEnginePlugin composite) {
                collect(composite.getPlugins(), into);
            }
        }
    }

    /**
     * The key of the execution's process definition, read from the definition the execution already holds (the
     * engine's deployment cache). Deliberately not {@code RepositoryService.getProcessDefinition}: that runs a nested
     * command with a READ authorization check on the definition, which would make every {@code flag()} call fail for
     * a user without READ when {@code authorizationEnabledForCustomCode} is on.
     *
     * @return the key, or {@code null} outside an execution
     * @throws IllegalStateException when the execution names a definition the engine cannot resolve
     */
    private static String processDefinitionKey(ExecutionEntity execution) {
        if (execution == null || execution.getProcessDefinitionId() == null) {
            return null;
        }
        ProcessDefinition definition = execution.getProcessDefinition();
        if (definition == null) {
            throw new IllegalStateException(PREFIX + "the process definition " + execution.getProcessDefinitionId()
                    + " of execution " + execution.getId() + " is not deployed");
        }
        return definition.getKey();
    }

    /** The BPMN execution of the running command, or {@code null} when none runs (a case execution is none). */
    private static ExecutionEntity currentExecution() {
        if (Context.getCoreExecutionContext() == null) {
            return null;
        }
        Object execution = Context.getCoreExecutionContext().getExecution();
        return execution instanceof ExecutionEntity entity ? entity : null;
    }
}
