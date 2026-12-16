/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import io.github.kthoms.operaton.plugin.sladeadlines.internal.DefaultSlas;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.LoggingSlaBreachListener;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.SlaBpmnParseFactory;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.SlaBreachJobHandler;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.SlaDispatcher;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.SlaJobLogIndexCheck;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.SlaParseListener;
import io.github.kthoms.operaton.plugin.sladeadlines.internal.SlaTimers;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.BpmnParseFactory;
import org.operaton.bpm.engine.impl.cfg.DefaultBpmnParseFactory;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that declares SLAs on processes and user tasks by extension property and reports breaches.
 *
 * <p>A process or user task declares {@code sla.duration} (an ISO 8601 duration such as {@code PT4H}) and optionally
 * {@code sla.name}. For a user task the plugin turns the properties into a {@code timeout} task listener with a timer,
 * so the engine itself creates the timer job with the task, deletes it when the task completes or is cancelled,
 * suspends it with the instance and migrates it with the task. For a process it schedules one persisted job that is
 * bound to no execution. When the duration has passed while the instance or task is still running, every
 * {@link SlaBreachListener} receives a {@link SlaBreach}. The model's own boundary timers are not touched. The
 * duration is resolved through the engine's business calendar manager, so a business calendar plugin that is installed
 * makes it count working time.
 *
 * <p>Registered through {@code processEnginePlugins}, as a bean by the Spring Boot starter, or in
 * {@code bpm-platform.xml} (the scalar properties). The configuration is validated in {@link #preInit}; an invalid
 * one fails the engine start. The plugin owns no threads and needs no {@code close()}. One plugin instance serves
 * one engine.
 *
 * <p>The plugin uses engine internals ({@code org.operaton.bpm.engine.impl}: the job handler SPI, the BPMN parse
 * factory, {@code MessageEntity}, {@code JobManager}); the build verifies them on every declared Operaton minor. It
 * installs its own {@code BpmnParseFactory} and refuses to start when the engine configuration has another one.
 */
public class SlaDeadlinesPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(SlaDeadlinesPlugin.class);
    private static final String PREFIX = "sla-deadlines: ";

    private boolean enabled = true;
    private boolean logBreaches = true;
    private String defaultSlasLines;
    private final Map<String, String> codeDefaults = new LinkedHashMap<>();
    private final List<SlaBreachListener> listeners = new CopyOnWriteArrayList<>();
    private boolean initialized;
    private int defaultCount;

    /** Whether SLA breaches are reported. */
    public boolean getEnabled() {
        return enabled;
    }

    /**
     * Switches the plugin to quiet mode: no process SLA is scheduled and no breach is reported, logged or counted.
     * The model is still read and the breach job handler stays registered, so jobs that already exist (the engine's
     * timers of user task SLAs, the breach jobs of process SLAs) run and complete without a report instead of failing.
     * Default {@code true}.
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Whether every breach is also logged as a {@code WARN} line. */
    public boolean getLogBreaches() {
        return logBreaches;
    }

    /** Logs every breach as one {@code WARN} line starting with {@code sla.breach}. Default {@code true}. */
    public void setLogBreaches(boolean logBreaches) {
        this.logBreaches = logBreaches;
    }

    /** The default SLAs as text, see {@link #setDefaultSlasLines}. */
    public String getDefaultSlasLines() {
        return defaultSlasLines;
    }

    /**
     * Default process SLAs by process definition key, as text for {@code bpm-platform.xml}, which can only pass
     * text: one {@code processDefinitionKey=duration} per line, for example {@code support-ticket=PT4H}. A process
     * that declares no {@code sla.*} property itself gets the default of its key; a declared SLA wins. Blank lines and
     * lines starting with {@code #} are skipped.
     */
    public void setDefaultSlasLines(String defaultSlasLines) {
        this.defaultSlasLines = defaultSlasLines;
    }

    /**
     * Adds a default process SLA built in code; call before the engine is built.
     *
     * @param processDefinitionKey the key of the process definition
     * @param duration an ISO 8601 duration, with an optional calendar selector (for example {@code @support:PT4H})
     * @throws SlaDeadlinesException if the key is empty, already has a default or the duration is invalid
     */
    public synchronized void addDefaultSla(String processDefinitionKey, String duration) {
        DefaultSlas.add(codeDefaults, processDefinitionKey, duration, PREFIX + "addDefaultSla");
    }

    /**
     * Adds a listener that receives every breach, after the log line; call before the engine is built.
     *
     * @throws IllegalStateException if the engine configuration was already initialised
     */
    public synchronized void addBreachListener(SlaBreachListener listener) {
        Objects.requireNonNull(listener, PREFIX + "listener must not be null");
        if (initialized) {
            throw new IllegalStateException(PREFIX + "listeners must be added before the engine is built");
        }
        listeners.add(listener);
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (initialized) {
            throw new IllegalStateException(
                    PREFIX + "this plugin instance already serves an engine; create one plugin per engine");
        }
        Map<String, String> defaults = new LinkedHashMap<>();
        try {
            defaults.putAll(DefaultSlas.parseLines(defaultSlasLines));
            for (Map.Entry<String, String> entry : codeDefaults.entrySet()) {
                DefaultSlas.add(defaults, entry.getKey(), entry.getValue(), PREFIX + "addDefaultSla");
            }
        } catch (SlaDeadlinesException e) {
            throw new IllegalArgumentException(PREFIX + e.getMessage(), e);
        }
        defaultCount = defaults.size();
        List<SlaBreachListener> all = new ArrayList<>();
        if (logBreaches) {
            all.add(new LoggingSlaBreachListener());
        }
        all.addAll(listeners);
        SlaDispatcher dispatcher = new SlaDispatcher(all, !enabled);
        registerJobHandler(configuration, new SlaBreachJobHandler(dispatcher));
        SlaTimers timers = new SlaTimers(configuration);
        registerParseFactory(configuration, new SlaBpmnParseFactory(timers));
        registerParseListener(configuration, new SlaParseListener(timers, dispatcher, defaults, enabled));
        initialized = true;
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobHandler<?> registered = configuration.getJobHandlers().get(SlaBreachJobHandler.TYPE);
        if (!(registered instanceof SlaBreachJobHandler)) {
            throw new IllegalStateException(PREFIX + "the job handler '" + SlaBreachJobHandler.TYPE
                    + "' is not registered in the engine (found: " + registered + ")");
        }
        LOG.info(
                "SLA deadlines {} ({} default SLAs, {} breach listeners, log line {})",
                enabled ? "active" : "disabled: no new SLA is scheduled, existing breach jobs still run",
                defaultCount,
                listeners.size(),
                logBreaches ? "on" : "off");
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        SlaJobLogIndexCheck.check((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration());
    }

    private static void registerJobHandler(ProcessEngineConfigurationImpl configuration, JobHandler<?> handler) {
        List<JobHandler<?>> handlers = new ArrayList<>(configuration.getCustomJobHandlers());
        for (JobHandler<?> existing : handlers) {
            if (SlaBreachJobHandler.TYPE.equals(existing.getType())) {
                throw new IllegalStateException(
                        PREFIX + "a job handler of type '" + SlaBreachJobHandler.TYPE + "' is already registered");
            }
        }
        handlers.add(handler);
        configuration.setCustomJobHandlers(handlers);
    }

    private static void registerParseFactory(
            ProcessEngineConfigurationImpl configuration, SlaBpmnParseFactory factory) {
        BpmnParseFactory existing = configuration.getBpmnParseFactory();
        if (existing != null && existing.getClass() != DefaultBpmnParseFactory.class) {
            throw new IllegalStateException(PREFIX + "the engine configuration already has a BPMN parse factory ("
                    + existing.getClass().getName() + "); the SLA deadlines plugin needs its own");
        }
        configuration.setBpmnParseFactory(factory);
    }

    private static void registerParseListener(
            ProcessEngineConfigurationImpl configuration, BpmnParseListener listener) {
        List<BpmnParseListener> parseListeners = configuration.getCustomPostBPMNParseListeners();
        if (parseListeners == null) {
            parseListeners = new ArrayList<>();
            configuration.setCustomPostBPMNParseListeners(parseListeners);
        }
        parseListeners.add(listener);
    }
}
