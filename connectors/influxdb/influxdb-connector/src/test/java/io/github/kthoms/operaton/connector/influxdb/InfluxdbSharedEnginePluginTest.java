/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The shared-engine variant of the README: {@code bpm-platform.xml} cannot express a map of connections or a
 * secret from the environment, so a small subclass of the plugin sets them and is registered with no properties.
 * This is that subclass, registered with no properties in a real engine, calling a stub of InfluxDB.
 */
class InfluxdbSharedEnginePluginTest {

    /** The class a deployer writes: reads the token from the environment (here a system property) and the URL. */
    public static class EnvInfluxdbPlugin extends InfluxdbPlugin {
        public EnvInfluxdbPlugin() {
            InfluxdbInstance instance = new InfluxdbInstance();
            instance.setUrl(System.getProperty("influxdb.test.url"));
            instance.setToken(System.getProperty("influxdb.test.token"));
            instance.setOrg("plant");
            instance.setBucket("sensors");
            instance.setRequestTimeout(Duration.ofSeconds(10));
            setConnections(Map.of("default", instance));
        }
    }

    @Test
    void theSubclassRegisteredWithNoPropertiesRunsAConnectorInAnEngine() {
        try (StubServer stub = new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", ""))) {
            System.setProperty("influxdb.test.url", stub.url());
            System.setProperty("influxdb.test.token", "shared-throwaway-token-0123456789");
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("influxdb-shared-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
            configuration.getProcessEnginePlugins().add(new EnvInfluxdbPlugin());
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                engine.getRepositoryService()
                        .createDeployment()
                        .addClasspathResource("bpmn/influxdb-write-literal.bpmn")
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("write-literal")
                        .getId();

                assertThat(engine.getHistoryService()
                                .createHistoricVariableInstanceQuery()
                                .processInstanceId(instanceId)
                                .variableName("written")
                                .singleResult()
                                .getValue())
                        .isEqualTo(1);
                assertThat(stub.requests()).hasSize(1);
                assertThat(stub.requests().get(0).authorization()).isEqualTo("Token shared-throwaway-token-0123456789");
                assertThat(stub.requests().get(0).body()).isEqualTo("m v=1i\n");
            } finally {
                engine.close();
                System.clearProperty("influxdb.test.url");
                System.clearProperty("influxdb.test.token");
            }
        }
    }

    @Test
    void theSubclassBuildsItsRegistryFromItsOwnConstructor() {
        try (StubServer stub = new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", ""))) {
            System.setProperty("influxdb.test.url", stub.url());
            System.setProperty("influxdb.test.token", "shared-throwaway-token-0123456789");
            EnvInfluxdbPlugin plugin = new EnvInfluxdbPlugin();
            plugin.preInit(null);

            assertThat(plugin.getRegistry().connectionNames()).containsExactly("default");
            assertThat(plugin.getRegistry()
                            .execute(
                                    InfluxdbOperation.WRITE,
                                    in("points", List.of(in("measurement", "m", "fields", in("v", 1))))))
                    .containsEntry("pointCount", 1);
            plugin.close();
        } finally {
            System.clearProperty("influxdb.test.url");
            System.clearProperty("influxdb.test.token");
        }
    }
}
