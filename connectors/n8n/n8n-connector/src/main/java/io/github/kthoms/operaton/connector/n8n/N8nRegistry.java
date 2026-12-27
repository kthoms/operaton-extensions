/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.context.CoreExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The N8n service of one process engine. The configuration is validated when the registry is
 * constructed, so a bad configuration stops the engine at startup; no network call is made before
 * the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the client is thread-safe.
 */
public final class N8nRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(N8nRegistry.class);

    private final N8nClient client;
    private final CallPasses callPasses = new CallPasses();

    /**
     * @param config the service configuration
     * @throws N8nException for a missing or invalid configuration
     */
    public N8nRegistry(N8nConfig config) {
        this(config, Sleeper.real(), Clock.systemUTC());
    }

    N8nRegistry(N8nConfig config, Sleeper sleeper, Clock clock) {
        this.client = init(config, sleeper, clock);
    }

    /** The one initialisation path of every constructor: the same null check, copy and validation. */
    private static N8nClient init(N8nConfig config, Sleeper sleeper, Clock clock) {
        if (config == null) {
            throw new N8nException("No n8n configuration: set at least the base URL");
        }
        N8nConfig snapshot = config.copy();
        snapshot.validate();
        if (snapshot.isInsecureRemote()) {
            LOG.warn("allow-insecure-http is set: n8n calls to {} are sent without TLS", snapshot.getBaseUrl());
        }
        return new N8nClient(snapshot, sleeper, clock);
    }

    /**
     * Fails for names that look like credentials or endpoints (case-insensitive): those are
     * configuration, never call input. For the delegate, which reads the local variables.
     *
     * @throws N8nException naming the offending parameter, never a value
     */
    public static void rejectForbiddenParameters(Set<String> names, String operation) {
        Params.rejectForbidden(names, operation);
    }

    /** The per-run call counter of the idempotency key derivation, owned by this registry (so by its engine). */
    public CallPasses callPasses() {
        return callPasses;
    }

    /** The {@code string-variable-limit} of the configuration. */
    public int stringVariableLimit() {
        return client.stringVariableLimit();
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws N8nException when called outside a command or when {@link N8nPlugin} is
     *     not registered with the engine
     */
    public static N8nRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new N8nException("No N8n registry: the n8n connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new N8nException("No N8n registry: the n8n connector must run inside a process engine command");
        }
        N8nPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new N8nException("N8nPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static N8nPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof N8nPlugin n8nPlugin) {
                return n8nPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                N8nPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * Runs one operation in the context of the current execution: the idempotency key of {@code trigger}
     * defaults to the key {@link JobContext} derives.
     *
     * @see N8nClient#execute(Map, JobContext)
     */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(parameters, currentJob(JobContext.needsDefaultKey(parameters), callPasses));
    }

    /**
     * Runs one operation.
     *
     * @param job the process context of the call
     * @see N8nClient#execute(Map, JobContext)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, JobContext job) {
        return client.execute(parameters, job);
    }

    /**
     * The process context of the current command, or {@link JobContext#NONE} outside a BPMN execution (no execution
     * context, or a CMMN one).
     */
    private static JobContext currentJob(boolean deriveKey, CallPasses passes) {
        CoreExecutionContext<?> context = Context.getCoreExecutionContext();
        if (!(context instanceof BpmnExecutionContext bpmn) || bpmn.getExecution() == null) {
            // the client reports the missing idempotency key as a parameter error
            return JobContext.NONE;
        }
        return JobContext.of(bpmn.getExecution(), deriveKey, passes);
    }
}
