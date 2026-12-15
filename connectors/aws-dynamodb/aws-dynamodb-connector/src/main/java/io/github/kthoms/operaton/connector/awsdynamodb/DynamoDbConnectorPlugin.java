/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the DynamoDB connectors ({@code aws-dynamodb-get}, {@code aws-dynamodb-put},
 * {@code aws-dynamodb-update}, {@code aws-dynamodb-query}, {@code aws-dynamodb-delete}) and the DynamoDB delegates
 * their named connections. The connectors themselves are registered through the Connect SPI and need no plugin;
 * the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * DynamoDbConnectionConfig shipments = new DynamoDbConnectionConfig();
 * shipments.setRegion("eu-central-1");
 * DynamoDbConnectorPlugin plugin = new DynamoDbConnectorPlugin();
 * plugin.setConnections(Map.of("default", shipments));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine to release the HTTP
 * connections.
 */
public class DynamoDbConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, DynamoDbConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private int stringVariableLimit = DynamoDbConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private DynamoDbConnectionRegistry registry;

    public DynamoDbConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public DynamoDbConnectorPlugin(DynamoDbConnectionRegistry registry) {
        this.registry = registry;
    }

    /** The connections by name. */
    public void setConnections(Map<String, DynamoDbConnectionConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text is stored as a JSON
     * object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000
     * stops the engine at startup. Applies to the registry the plugin builds itself; a registry passed to the
     * constructor carries its own limit.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new DynamoDbConnectionRegistry(connections, defaultConnection, stringVariableLimit);
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new DynamoDbConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized DynamoDbConnectionRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null) {
            registry.close();
        }
    }
}
