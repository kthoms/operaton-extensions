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
package io.github.kthoms.operaton.connector.cassandra;

import com.datastax.oss.driver.api.core.CqlSession;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code cassandra-*} connectors and the Cassandra delegates their connections.
 * Register it in {@code processEnginePlugins}:
 *
 * <pre>{@code
 * CassandraConnectionProperties events = new CassandraConnectionProperties();
 * events.setContactPoints(List.of("cassandra.example.org:9042"));
 * events.setLocalDatacenter("dc1");
 * events.setKeyspace("events");
 * events.setUsername("app");
 * events.setPassword(secret);
 * events.setTls(true);
 *
 * CassandraConnectorPlugin plugin = new CassandraConnectorPlugin();
 * plugin.setConnections(Map.of("default", events));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN.
 *
 * <p>Sessions created by the plugin live until {@link #close()}; call it after closing the engine. With a prebuilt
 * registry ({@link #CassandraConnectorPlugin(CassandraSessionRegistry)}) the caller owns its lifecycle. One plugin per
 * engine. The sessions are built when the engine is configured ({@code postInit}), so an unreachable cluster or an
 * invalid setting stops the engine start.
 */
public class CassandraConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(CassandraConnectorPlugin.class);

    private Map<String, CassandraConnectionProperties> connections = new LinkedHashMap<>();
    private Map<String, CqlSession> sessions = new LinkedHashMap<>();

    private volatile CassandraSessionRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile String engineName;

    public CassandraConnectorPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public CassandraConnectorPlugin(CassandraSessionRegistry registry) {
        this.registry = registry;
    }

    /** Connections built from settings, by name. */
    public void setConnections(Map<String, CassandraConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** Ready sessions by name; the plugin never closes them. */
    public void setSessions(Map<String, CqlSession> sessions) {
        this.sessions = new LinkedHashMap<>(sessions);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new CassandraSessionRegistry(connections, sessions);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        try {
            CassandraConnectors.register(engineName, registry);
        } catch (RuntimeException e) {
            if (ownsRegistry) {
                registry.close();
            }
            throw e;
        }
        LOG.info("Cassandra connector registered for process engine '{}'", engineName);
    }

    /** Unregisters from the engine and closes the sessions this plugin created. Idempotent. */
    @Override
    public void close() {
        CassandraSessionRegistry current = registry;
        if (current != null && engineName != null) {
            CassandraConnectors.unregister(engineName, current);
        }
        if (current != null && ownsRegistry) {
            current.close();
        }
    }
}
