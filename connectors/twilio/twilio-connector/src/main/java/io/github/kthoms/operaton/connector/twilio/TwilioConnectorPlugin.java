/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Supplies the Twilio accounts to the connectors ({@code twilio-send-message}, {@code twilio-fetch-message},
 * {@code twilio-verify-start}, {@code twilio-verify-check}) and the delegates, per engine. The connectors
 * themselves are registered through the Connect SPI and need no plugin; the plugin only holds the configuration.
 *
 * <pre>{@code
 * TwilioAccountConfig sms = new TwilioAccountConfig();
 * sms.setAccountSid(System.getenv("TWILIO_ACCOUNT_SID"));
 * sms.setApiKeySid(System.getenv("TWILIO_API_KEY_SID"));
 * sms.setApiKeySecret(System.getenv("TWILIO_API_KEY_SECRET"));
 * sms.setDefaultFrom(System.getenv("TWILIO_FROM"));
 * TwilioConnectorPlugin plugin = new TwilioConnectorPlugin();
 * plugin.setAccounts(Map.of("sms", sms));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. There is nothing to close: the plugin owns no threads or
 * connections of its own; the JDK HTTP clients keep one daemon selector thread each.
 */
public class TwilioConnectorPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(TwilioConnectorPlugin.class);

    private Map<String, TwilioAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private TwilioAccountRegistry registry;

    public TwilioConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public TwilioConnectorPlugin(TwilioAccountRegistry registry) {
        this.registry = registry;
    }

    /** The accounts by name. */
    public void setAccounts(Map<String, TwilioAccountConfig> accounts) {
        if (accounts == null) {
            throw new TwilioException("The Twilio accounts must not be null");
        }
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new TwilioAccountRegistry(accounts, defaultAccount);
        }
    }

    /**
     * Warns for every account whose worst-case call time exceeds the engine's job lock time: such a job can be
     * run again by another node while the first still waits for Twilio, and the message would be sent twice.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing Twilio call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().accountsExceeding(lock)) {
            LOG.warn(
                    "Twilio account '{}': the worst-case call time ({}) is longer than the job lock time ({} ms);"
                            + " a slow call can make another node run the job again (duplicate message). Lower"
                            + " request-timeout, max-retries or max-retry-wait, or raise the job executor's"
                            + " lockTimeInMillis",
                    name,
                    getRegistry().account(name).config().worstCaseCall(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized TwilioAccountRegistry getRegistry() {
        if (registry == null) {
            throw new TwilioException("The TwilioConnectorPlugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
