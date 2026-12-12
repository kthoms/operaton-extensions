/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mail;

import io.github.kthoms.operaton.connector.mail.config.MailSettings;
import io.github.kthoms.operaton.connector.mail.service.MailService;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code mail-send}, {@code mail-poll} and {@code mail-delete} connectors their
 * configuration for one engine. Without it the connectors read {@code mail-config.properties} (see {@link
 * MailSettings#loadDefault()}).
 *
 * <p>The plugin owns the {@link MailService}; the connectors find the plugin among the plugins of the engine that
 * executes them, so several engines in one JVM can use different mail accounts. It requires the Operaton Connect engine plugin ({@code ConnectProcessEnginePlugin}) to be registered as
 * well. Instances are thread-safe once configured.
 */
public class MailConnectorPlugin extends AbstractProcessEnginePlugin {

    private MailService mailService;
    private MailSettings settings;
    private String configLocation;
    private int stringVariableLimit = MailService.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;

    public MailConnectorPlugin() {}

    public MailConnectorPlugin(MailService mailService) {
        this.mailService = mailService;
    }

    /** Settings built in code. */
    public void setSettings(MailSettings settings) {
        this.settings = settings;
    }

    /** Location of a properties file: {@code classpath:name} or a file path. */
    public void setConfigLocation(String configLocation) {
        this.configLocation = configLocation;
    }

    /**
     * The longest text the inbound poller stores as a string variable, 1 to 4000; longer text is stored as a JSON
     * object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops
     * the engine at startup. Applies to the service the plugin builds itself; a service passed to the constructor
     * carries its own limit.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /** The service the connectors use, available after configuration. */
    public MailService getMailService() {
        return mailService;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (mailService == null) {
            MailSettings resolved = settings;
            if (resolved == null) {
                resolved = configLocation != null ? MailSettings.load(configLocation) : MailSettings.loadDefault();
            }
            mailService = new MailService(resolved, stringVariableLimit);
        } else if (stringVariableLimitSet && stringVariableLimit != mailService.stringVariableLimit()) {
            throw new MailConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + mailService.stringVariableLimit()
                    + " of the service it was given: set the limit on the service");
        }
    }
}
