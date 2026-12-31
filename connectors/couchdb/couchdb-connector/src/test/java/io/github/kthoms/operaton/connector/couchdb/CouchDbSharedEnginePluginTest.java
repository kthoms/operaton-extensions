/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The shared-engine variant of the README: {@code bpm-platform.xml} cannot express a map of connections or a secret
 * from the environment, so a small subclass of the plugin sets them and is registered with no properties. This is that
 * subclass, registered with no properties in a real engine, calling a stub of CouchDB.
 */
class CouchDbSharedEnginePluginTest {

    /** The class a deployer writes: reads URL and credentials from the environment (here system properties). */
    public static class EnvCouchDbConnectorPlugin extends CouchDbConnectorPlugin {
        public EnvCouchDbConnectorPlugin() {
            CouchDbConnectionProperties couch = new CouchDbConnectionProperties();
            couch.setUrl(System.getProperty("couchdb.test.url"));
            couch.setUsername(System.getProperty("couchdb.test.username"));
            couch.setPassword(System.getProperty("couchdb.test.password"));
            couch.setDefaultDatabase("inspections");
            setConnections(Map.of("default", couch));
        }
    }

    @Test
    void theSubclassRegisteredWithNoPropertiesRunsAConnectorInAnEngine() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body =
                    "{\"_id\": \"i-1\", \"_rev\": \"1-abc\", \"status\": \"OPEN\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        System.setProperty(
                "couchdb.test.url", "http://127.0.0.1:" + server.getAddress().getPort());
        System.setProperty("couchdb.test.username", "app");
        System.setProperty("couchdb.test.password", "throwaway");
        EnvCouchDbConnectorPlugin plugin = new EnvCouchDbConnectorPlugin();
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("couchdb-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/couchdb-shared.bpmn")
                    .deploy();
            String instanceId = engine.getRuntimeService()
                    .startProcessInstanceByKey("shared-get")
                    .getId();

            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instanceId)
                            .variableName("status")
                            .singleResult()
                            .getValue())
                    .isEqualTo("OPEN");
            assertThat(requests).containsExactly("GET /inspections/i-1 Basic YXBwOnRocm93YXdheQ==");
        } finally {
            engine.close();
            plugin.close();
            server.stop(0);
            System.clearProperty("couchdb.test.url");
            System.clearProperty("couchdb.test.username");
            System.clearProperty("couchdb.test.password");
        }
    }
}
