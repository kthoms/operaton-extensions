/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectorException;
import io.github.kthoms.operaton.connector.neo4j.Neo4jDriverRegistry;
import io.github.kthoms.operaton.connector.neo4j.Neo4jPlugin;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property binding, the switch, the conditional beans and the plugin in a real engine (TEST-11); nothing here connects
 * to a server (the driver connects lazily).
 */
class Neo4jAutoConfigurationTest {

    private static final String PREFIX = Neo4jProperties.PREFIX + ".";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(Neo4jAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Neo4jPlugin.class).hasBean("neo4jPlugin");
            assertThat(context.getBean(Neo4jProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(Neo4jPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Neo4jPlugin.class);
            assertThat(context.getBean(Neo4jProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void buildsConnectionsFromProperties() {
        runner.withPropertyValues(
                        PREFIX + "connections.default.uri=bolt://localhost:27999",
                        PREFIX + "connections.default.database=fraud",
                        PREFIX + "connections.default.username=neo4j",
                        PREFIX + "connections.default.password=secret",
                        PREFIX + "connections.default.default-max-rows=50",
                        PREFIX + "connections.default.max-rows-limit=60",
                        PREFIX + "connections.default.default-timeout=5s",
                        PREFIX + "connections.default.max-depth=8",
                        PREFIX + "connections.default.max-values=500",
                        PREFIX + "connections.default.string-variable-limit=3000",
                        PREFIX + "connections.default.max-pool-size=3",
                        PREFIX + "connections.default.connect-timeout=2s",
                        PREFIX + "connections.default.connection-acquisition-timeout=3s",
                        PREFIX + "connections.default.max-transaction-retry-time=4s",
                        PREFIX + "connections.archive.uri=neo4j+s://localhost:27999",
                        PREFIX + "connections.archive.bearer-token=token")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    Neo4jDriverRegistry registry = context.getBean(Neo4jDriverRegistry.class);
                    assertThat(registry.names()).containsExactly("default", "archive");
                    Neo4jDriverRegistry.Connection connection = registry.connection("default");
                    assertThat(connection.database()).isEqualTo("fraud");
                    assertThat(connection.defaultMaxRows()).isEqualTo(50);
                    assertThat(connection.maxRowsLimit()).isEqualTo(60);
                    assertThat(connection.defaultTimeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(connection.maxDepth()).isEqualTo(8);
                    assertThat(connection.maxValues()).isEqualTo(500);
                    assertThat(connection.stringVariableLimit()).isEqualTo(3000);
                    assertThat(registry.connection("archive").database()).isNull();
                });
    }

    @Test
    void bindsTlsAndPlaintextSettings() {
        runner.withPropertyValues(
                        PREFIX + "connections.default.uri=bolt://db.example.org:7687",
                        PREFIX + "connections.default.allow-plaintext=true",
                        PREFIX + "connections.tls.uri=bolt://db.example.org:7687",
                        PREFIX + "connections.tls.tls=true",
                        PREFIX + "connections.tls.tls-allow-invalid-hostnames=true")
                .run(context -> assertThat(context).hasNotFailed());
        // without the opt-in the same uri is refused
        runner.withPropertyValues(PREFIX + "connections.default.uri=bolt://db.example.org:7687")
                .run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining("allow-plaintext"));
    }

    @Configuration(proxyBeanMethods = false)
    static class DriverConfig {
        @Bean(destroyMethod = "close")
        Driver appDriver() {
            return GraphDatabase.driver("bolt://localhost:27999", AuthTokens.none());
        }
    }

    @Test
    void resolvesADriverBeanNamedByTheProperty() {
        runner.withUserConfiguration(DriverConfig.class)
                .withPropertyValues(
                        PREFIX + "connections.graph.bean-name=appDriver", PREFIX + "connections.graph.database=fraud")
                .run(context -> {
                    Neo4jDriverRegistry registry = context.getBean(Neo4jDriverRegistry.class);
                    assertThat(registry.connection("graph").driver()).isSameAs(context.getBean(Driver.class));
                    assertThat(registry.connection("graph").database()).isEqualTo("fraud");
                });
    }

    @Test
    void doesNotExposeABeanThatNoPropertyNames() {
        runner.withUserConfiguration(DriverConfig.class)
                .run(context -> assertThat(
                                context.getBean(Neo4jDriverRegistry.class).names())
                        .isEmpty());
    }

    @Test
    void refusesToStartWhenTheNamedBeanIsMissing() {
        runner.withPropertyValues(PREFIX + "connections.graph.bean-name=nope").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(Neo4jConnectorException.class.getName());
        });
    }

    @Test
    void refusesToStartForInvalidSettings() {
        runner.withPropertyValues(
                        PREFIX + "connections.bad.uri=bolt://localhost", PREFIX + "connections.bad.max-pool-size=0")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues(PREFIX + "connections.bad.uri=ftp://localhost")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Neo4jPlugin.class);
            assertThat(context.getBean(Neo4jPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            Neo4jPlugin plugin = context.getBean(Neo4jPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("neo4j-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                BpmnModelInstance model = Bpmn.createExecutableProcess("pluginSmoke")
                        .startEvent()
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("pluginSmoke.bpmn", model)
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("pluginSmoke")
                        .getId();
                assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .count())
                        .isZero();
                assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count())
                        .isEqualTo(1);
            } finally {
                engine.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final Neo4jPlugin PLUGIN = new Neo4jPlugin();

        @Bean
        Neo4jPlugin neo4jPlugin() {
            return PLUGIN;
        }
    }
}
