/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code influxdb-*} connectors and the InfluxDB delegates their
 * connections. The connector classes are found through the Connect SPI, but they call InfluxDB only
 * with the configuration this plugin validated for the engine; without the plugin every call fails.
 *
 * <pre>{@code
 * InfluxdbInstance machines = new InfluxdbInstance();
 * machines.setUrl("https://influx.example.org:8086");
 * machines.setToken(System.getenv("INFLUXDB_TOKEN"));
 * machines.setOrg("plant");
 * machines.setBucket("sensors");
 *
 * InfluxdbPlugin plugin = new InfluxdbPlugin();
 * plugin.setConnections(Map.of("default", machines));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Call {@link #close()} after closing the engine: it closes the HTTP clients and is idempotent. Spring Boot closes
 * the plugin bean with the context.
 *
 * <p>The connectors need the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run from
 * BPMN. Thread-safe once the engine is built. One plugin per engine.
 */
public class InfluxdbPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, InfluxdbInstance> connections = new LinkedHashMap<>();
    private int stringVariableLimit = InfluxdbRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private InfluxdbRegistry registry;
    private boolean closed;

    /** The connections by name; validated when the engine initialises. */
    public synchronized void setConnections(Map<String, InfluxdbInstance> connections) {
        this.connections = connections == null ? new LinkedHashMap<>() : new LinkedHashMap<>(connections);
    }

    /** The {@code string-variable-limit}: 1 to 4000, default 2000. */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** Creates the registry from the settings; idempotent: a second call keeps the registry. */
    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new InfluxdbRegistry(connections, stringVariableLimit);
            closed = false;
        }
    }

    /**
     * The registry, available after the engine configuration was initialised.
     *
     * @return the registry
     * @throws IllegalStateException before initialisation and after {@link #close()}
     */
    public synchronized InfluxdbRegistry getRegistry() {
        if (closed) {
            throw new IllegalStateException("The plugin was closed");
        }
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /**
     * Ends the plugin's use and closes the HTTP clients: {@code java.net.http.HttpClient} is {@link AutoCloseable}
     * from Java 21 and holds no closeable resource before. A client that fails to close is logged, never silent.
     * Idempotent.
     */
    @Override
    public synchronized void close() {
        if (registry != null) {
            registry.close();
        }
        registry = null;
        closed = true;
    }
}
