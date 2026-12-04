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
package io.github.kthoms.operaton.connector.mongodb;

import com.mongodb.client.MongoClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code mongodb-*} connectors and the MongoDB delegates their connections.
 * Register it in {@code processEnginePlugins}:
 *
 * <pre>{@code
 * MongoConnectionProperties business = new MongoConnectionProperties();
 * business.setUri("mongodb://mongo.example.org:27017/business");
 * business.setUsername("app");
 * business.setPassword(secret);
 * business.setTls(true);
 *
 * MongoConnectorPlugin plugin = new MongoConnectorPlugin();
 * plugin.setConnections(Map.of("default", business));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN.
 *
 * <p>Clients created by the plugin live until {@link #close()}; call it after closing the engine. With a prebuilt
 * registry ({@link #MongoConnectorPlugin(MongoClientRegistry)}) the caller owns its lifecycle. One plugin per engine.
 */
public class MongoConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MongoConnectorPlugin.class);

    private Map<String, MongoConnectionProperties> connections = new LinkedHashMap<>();
    private Map<String, MongoClient> clients = new LinkedHashMap<>();

    private volatile MongoClientRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile String engineName;

    public MongoConnectorPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public MongoConnectorPlugin(MongoClientRegistry registry) {
        this.registry = registry;
    }

    /** Connections built from settings, by name. */
    public void setConnections(Map<String, MongoConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** Ready clients by name; the plugin never closes them. */
    public void setClients(Map<String, MongoClient> clients) {
        this.clients = new LinkedHashMap<>(clients);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new MongoClientRegistry(connections, clients);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        try {
            MongoConnectors.register(engineName, registry);
        } catch (RuntimeException e) {
            if (ownsRegistry) {
                registry.close();
            }
            throw e;
        }
        LOG.info("MongoDB connector registered for process engine '{}'", engineName);
    }

    /** Unregisters from the engine and closes the clients this plugin created. Idempotent. */
    @Override
    public void close() {
        MongoClientRegistry current = registry;
        if (current != null && engineName != null) {
            MongoConnectors.unregister(engineName, current);
        }
        if (current != null && ownsRegistry) {
            current.close();
        }
    }
}
