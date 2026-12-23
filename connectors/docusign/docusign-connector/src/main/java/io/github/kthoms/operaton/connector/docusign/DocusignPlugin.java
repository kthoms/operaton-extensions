/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hooks the DocuSign connector into a process engine: it gives the delegates of the package {@code
 * ...docusign.delegate} their {@link DocusignClient} and, when Connect HMAC keys are configured, builds the {@link
 * DocusignConnectHandler} that correlates DocuSign Connect events. An invalid configuration, private key or host stops
 * the engine from starting. Register it once per engine; every engine that shares the database and may run a DocuSign
 * task needs it. In Spring Boot the starter registers it.
 *
 * <pre>{@code
 * DocusignConfig config = new DocusignConfig();
 * config.setAccountId(System.getenv("DOCUSIGN_ACCOUNT_ID"));
 * config.setIntegrationKey(System.getenv("DOCUSIGN_INTEGRATION_KEY"));
 * config.setUserId(System.getenv("DOCUSIGN_USER_ID"));
 * config.setPrivateKey(System.getenv("DOCUSIGN_PRIVATE_KEY"));
 * configuration.getProcessEnginePlugins().add(new DocusignPlugin(config));
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class DocusignPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(DocusignPlugin.class);

    private DocusignConfig config;
    private Clock clock = Clock.systemUTC();
    private Sleeper sleeper = Sleeper.real();
    private volatile DocusignClient client;
    private volatile DocusignConnectHandler connectHandler;

    /** A plugin whose settings are set with {@link #setConfig}. */
    public DocusignPlugin() {}

    /** A plugin with its settings. */
    public DocusignPlugin(DocusignConfig config) {
        this.config = config;
    }

    /** The settings; validated when the engine starts. */
    public void setConfig(DocusignConfig config) {
        this.config = config;
    }

    public DocusignConfig getConfig() {
        return config;
    }

    /** For tests: the clock used for tokens and the replay window. */
    public void setClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** For tests: how retries wait. */
    public void setSleeper(Sleeper sleeper) {
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (config == null) {
            throw new DocusignException("docusign: the DocusignPlugin has no configuration (setConfig)");
        }
        client = new DocusignClient(config, clock, sleeper);
    }

    /**
     * Warns when {@code max-call-duration} reaches the job executor's lock time: a create call that outlives the lock
     * lets another node run the job again while the first still runs, and both can miss the envelope in their lookup
     * and create one each.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info(
                    "DocuSign: the engine has no job executor; not comparing max-call-duration with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        if (config.getMaxCallDuration().toMillis() >= lock) {
            LOG.warn(
                    "DocuSign: max-call-duration ({}) reaches the job executor's lock time ({} ms): a slow call can make"
                            + " another node run the job again while it still runs and create a second envelope."
                            + " Lower max-call-duration or raise the job executor's lockTimeInMillis",
                    config.getMaxCallDuration(),
                    lock);
        }
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine engine) {
        if (config.getConnectHmacKeyCount() > 0) {
            connectHandler =
                    new DocusignConnectHandler(engine.getRuntimeService(), engine.getHistoryService(), config, clock);
        }
    }

    /** The client, available once the engine configuration was initialised. */
    public DocusignClient client() {
        DocusignClient c = client;
        if (c == null) {
            throw new DocusignException("docusign: the DocusignPlugin was not initialised by a process engine yet");
        }
        return c;
    }

    /**
     * The Connect handler, available once the engine is built and {@code connect.hmac-keys} is configured.
     *
     * @throws DocusignException otherwise
     */
    public DocusignConnectHandler connectHandler() {
        DocusignConnectHandler h = connectHandler;
        if (h == null) {
            throw new DocusignException(
                    "docusign: no Connect handler: the engine is not built yet or connect.hmac-keys is empty");
        }
        return h;
    }

    /**
     * The plugin of the engine that runs the current command; also found inside the composite plugin Spring Boot
     * wraps plugins in.
     *
     * @throws DocusignException outside a command or when the plugin is not registered
     */
    public static DocusignPlugin current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new DocusignException("docusign: the delegate must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new DocusignException("docusign: the delegate must run inside a process engine command");
        }
        DocusignPlugin found = find(configuration.getProcessEnginePlugins());
        if (found == null) {
            throw new DocusignException("docusign: DocusignPlugin is not registered with process engine '"
                    + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
        }
        return found;
    }

    private static DocusignPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof DocusignPlugin docusign) {
                return docusign;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                DocusignPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
