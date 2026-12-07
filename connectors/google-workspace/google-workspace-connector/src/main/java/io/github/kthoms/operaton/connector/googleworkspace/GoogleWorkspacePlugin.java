/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import io.github.kthoms.operaton.connector.googleworkspace.internal.LongText;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code google-workspace} connector and {@link
 * io.github.kthoms.operaton.connector.googleworkspace.delegate.GoogleWorkspaceDelegate} their named
 * Google accounts. The connector itself is registered through the Connect SPI and needs no plugin;
 * the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * GoogleAccountConfig account = new GoogleAccountConfig();
 * account.setServiceAccountKeyPath("/etc/operaton/google-sa.json");
 * GoogleWorkspacePlugin plugin = new GoogleWorkspacePlugin();
 * plugin.setAccounts(Map.of("default", account));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class GoogleWorkspacePlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Default longest text result stored as a string variable: 2000, the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private Map<String, GoogleAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private GoogleWorkspaceRegistry registry;
    private boolean ownsRegistry;

    public GoogleWorkspacePlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GoogleWorkspacePlugin(GoogleWorkspaceRegistry registry) {
        this.registry = registry;
    }

    /** The account configurations by name. */
    public void setAccounts(Map<String, GoogleAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    /**
     * Longest text result the delegate stores as a string variable, 1 to 4000; longer text is stored as a
     * JSON object value. Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on
     * Oracle; on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 the column holds 4000. A value outside
     * 1 to 4000 stops the engine at startup. With a ready registry, set it on the registry instead: a different value
     * here stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new GoogleWorkspaceRegistry(accounts, defaultAccount, stringVariableLimit);
            ownsRegistry = true;
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException(
                    "string-variable-limit " + stringVariableLimit + " was set on the plugin, but"
                            + " the plugin was given a ready registry with string-variable-limit "
                            + registry.stringVariableLimit()
                            + "; set the limit on the registry (the GoogleWorkspaceRegistry constructor) instead");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GoogleWorkspaceRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** Closes the registry only when the plugin created it itself; a registry passed in stays its owner's. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
