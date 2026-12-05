/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin of the correlation inbox: registers the job handler that delivers inbox entries
 * and creates (or checks) the inbox table.
 *
 * <pre>{@code
 * CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();
 * plugin.setMaxAttempts(20);
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * Register it on every node that runs a job executor; nodes without it cannot run the delivery jobs.
 * Configure it through the setters before the engine is built; the instance is not changed afterwards.
 * The plugin changes nothing for processes that never use {@link CorrelationInbox}: it adds a table and
 * a job handler type.
 *
 * <p>The table is created in {@code postInit}, i.e. before the engine (and its job executor) starts.
 * The settings are validated in {@code preInit}; invalid values refuse to start the engine.
 */
public class CorrelationInboxPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(CorrelationInboxPlugin.class);

    private Duration initialDelay = Duration.ofSeconds(10);
    private double backoffMultiplier = 2.0;
    private Duration maxDelay = Duration.ofHours(1);
    private int maxAttempts = 10;
    private Duration defaultTtl;
    private int jobRetries = 3;
    private Boolean createTable;

    private CorrelationInboxJobHandler handler;

    /** Delay after the first attempt without a match; default 10 seconds. */
    public void setInitialDelay(Duration initialDelay) {
        this.initialDelay = initialDelay;
    }

    /**
     * {@link #setInitialDelay} for {@code bpm-platform.xml}, in milliseconds. The engine applies a plugin's
     * properties with a helper that converts only int, long, float and boolean (everything else is passed as text), so
     * the {@code Duration}, {@code double} and {@code Boolean} settings have these counterparts with their own names.
     */
    public void setInitialDelayMillis(long millis) {
        setInitialDelay(Duration.ofMillis(millis));
    }

    /** Factor between two delays; default 2.0, at least 1.0. */
    public void setBackoffMultiplier(double backoffMultiplier) {
        this.backoffMultiplier = backoffMultiplier;
    }

    /** {@link #setBackoffMultiplier} for {@code bpm-platform.xml}: the factor as text, for example {@code 1.5}. */
    public void setBackoffMultiplierText(String multiplier) {
        if (multiplier == null) {
            throw new IllegalArgumentException("property 'backoffMultiplierText' needs a value");
        }
        try {
            double parsed = Double.parseDouble(multiplier.strip());
            if (!Double.isFinite(parsed)) {
                throw new IllegalArgumentException("property 'backoffMultiplierText' must be a finite number");
            }
            setBackoffMultiplier(parsed);
        } catch (NumberFormatException e) {
            // no cause: the parser's message quotes the value
            throw new IllegalArgumentException("property 'backoffMultiplierText' is not a number");
        }
    }

    /** Upper bound of the delay; default 1 hour. */
    public void setMaxDelay(Duration maxDelay) {
        this.maxDelay = maxDelay;
    }

    /** {@link #setMaxDelay} for {@code bpm-platform.xml}, in milliseconds. */
    public void setMaxDelayMillis(long millis) {
        setMaxDelay(Duration.ofMillis(millis));
    }

    /** Attempts without a match until an entry is dead; default 10. */
    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    /** Time to live of requests without their own; default none (an entry is tried until max attempts). */
    public void setDefaultTtl(Duration defaultTtl) {
        this.defaultTtl = defaultTtl;
    }

    /** {@link #setDefaultTtl} for {@code bpm-platform.xml}, in milliseconds. */
    public void setDefaultTtlMillis(long millis) {
        setDefaultTtl(Duration.ofMillis(millis));
    }

    /**
     * Retries of a delivery job for failures other than "no match", for example a failing service task of
     * the receiving process; default 3. When they are used up the engine raises an incident.
     */
    public void setJobRetries(int jobRetries) {
        this.jobRetries = jobRetries;
    }

    /**
     * Whether the plugin creates the inbox table when it is missing. {@code null} (default) follows the
     * engine: create unless {@code databaseSchemaUpdate} is {@code false}. When off, a missing table
     * refuses to start the engine.
     */
    public void setCreateTable(Boolean createTable) {
        this.createTable = createTable;
    }

    /**
     * {@link #setCreateTable} for {@code bpm-platform.xml}: {@code true} or {@code false}; leave the property out to
     * follow the engine.
     */
    public void setCreateTableEnabled(boolean createTable) {
        setCreateTable(createTable);
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        InboxSettings settings = new InboxSettings(
                configuration.getDatabaseTablePrefix() == null ? "" : configuration.getDatabaseTablePrefix(),
                initialDelay,
                backoffMultiplier,
                maxDelay,
                maxAttempts,
                defaultTtl,
                jobRetries);
        handler = new CorrelationInboxJobHandler(settings);

        // the engine's default list is immutable: copy it
        List<JobHandler<?>> custom = new ArrayList<>();
        if (configuration.getCustomJobHandlers() != null) {
            custom.addAll(configuration.getCustomJobHandlers());
        }
        for (JobHandler<?> existing : custom) {
            if (CorrelationInboxJobHandler.TYPE.equals(existing.getType())) {
                throw new IllegalStateException("A job handler of the type '" + CorrelationInboxJobHandler.TYPE
                        + "' is already registered: " + existing.getClass().getName()
                        + "; register the CorrelationInboxPlugin only once per engine");
            }
        }
        custom.add(handler);
        configuration.setCustomJobHandlers(custom);

        // one InboxTxSession per command context registers the commit and rollback hooks once
        List<SessionFactory> sessionFactories = new ArrayList<>();
        if (configuration.getCustomSessionFactories() != null) {
            sessionFactories.addAll(configuration.getCustomSessionFactories());
        }
        sessionFactories.add(new InboxTxSession.Factory());
        configuration.setCustomSessionFactories(sessionFactories);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (configuration.getJobHandlers().get(CorrelationInboxJobHandler.TYPE) != handler) {
            throw new IllegalStateException("The job handler type '" + CorrelationInboxJobHandler.TYPE
                    + "' is used by another job handler; the correlation inbox cannot deliver");
        }
        boolean create = createTable != null
                ? createTable
                : !ProcessEngineConfigurationImpl.DB_SCHEMA_UPDATE_FALSE.equals(
                        configuration.getDatabaseSchemaUpdate());
        InboxTable.ensure(configuration.getDataSource(), handler.settings().table(), create);
        LOG.debug(
                "Correlation inbox ready: table {}, settings {}",
                handler.settings().table(),
                handler.settings());
    }
}
