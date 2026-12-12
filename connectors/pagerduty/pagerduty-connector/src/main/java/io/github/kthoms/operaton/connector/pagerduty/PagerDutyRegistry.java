/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;

/**
 * The PagerDuty service of one process engine. The configuration is validated when the registry is
 * constructed, so a bad configuration stops the engine at startup; no network call is made before
 * the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the client is thread-safe.
 */
public final class PagerDutyRegistry {

    private final PagerDutyClient client;

    /**
     * @param config the service configuration
     * @throws PagerDutyException for a missing or invalid configuration
     */
    public PagerDutyRegistry(PagerDutyConfig config) {
        if (config == null) {
            throw new PagerDutyException("No PagerDuty configuration: set the routing key and the endpoint");
        }
        PagerDutyConfig snapshot = config.copy();
        snapshot.validate();
        this.client = new PagerDutyClient(snapshot, Sleeper.real());
    }

    PagerDutyRegistry(PagerDutyConfig config, Sleeper sleeper) {
        PagerDutyConfig snapshot = config.copy();
        snapshot.validate();
        this.client = new PagerDutyClient(snapshot, sleeper);
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws PagerDutyException when called outside a command or when {@link PagerDutyPlugin} is
     *     not registered with the engine
     */
    public static PagerDutyRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new PagerDutyException(
                    "No PagerDuty registry: the pagerduty connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new PagerDutyException(
                    "No PagerDuty registry: the pagerduty connector must run inside a process engine command");
        }
        PagerDutyPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new PagerDutyException("PagerDutyPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static PagerDutyPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof PagerDutyPlugin pagerDutyPlugin) {
                return pagerDutyPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                PagerDutyPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * Runs one operation, defaulting the dedup key of {@code trigger} to the process instance id of
     * the current execution.
     *
     * @see PagerDutyClient#execute(Map, String)
     */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        Object dedupKey = parameters.get("dedupKey");
        String fallback = dedupKey == null || dedupKey.toString().isBlank() ? processInstanceId() : null;
        return execute(parameters, fallback);
    }

    /**
     * Runs one operation.
     *
     * @param defaultDedupKey the dedup key used when the call names none; may be {@code null}
     * @see PagerDutyClient#execute(Map, String)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, String defaultDedupKey) {
        return client.execute(parameters, defaultDedupKey);
    }

    /** The process instance id of the current execution, or {@code null} outside a process instance. */
    private static String processInstanceId() {
        try {
            ExecutionEntity execution = Context.getBpmnExecutionContext().getExecution();
            return execution == null ? null : execution.getProcessInstanceId();
        } catch (IllegalStateException e) {
            // no command context: the client reports the missing dedup key as a parameter error
            return null;
        }
    }
}
