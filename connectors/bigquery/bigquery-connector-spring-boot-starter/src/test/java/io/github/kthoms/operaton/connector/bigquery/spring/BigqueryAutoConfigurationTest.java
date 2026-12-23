/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionConfig;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.BigqueryPlugin;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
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
 * Property binding (every property of the starter and of a connection), the switch, startup failures, the
 * conditional beans and the plugin in a real engine (TEST-11).
 */
class BigqueryAutoConfigurationTest {

    private static final String PREFIX = BigqueryProperties.PREFIX + ".";

    private static final String CONN = PREFIX + "connections.main.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BigqueryAutoConfiguration.class))
            .withPropertyValues(
                    CONN + "project-id=my-project", CONN + "anonymous=true", CONN + "endpoint=http://localhost:1");

    @Test
    void registersTheRegistryThePluginAndTheDelegatesByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context)
                    .hasSingleBean(BigqueryPlugin.class)
                    .hasBean("bigqueryPlugin")
                    .hasSingleBean(BigqueryConnectionRegistry.class)
                    .hasBean("bigqueryQueryDelegate")
                    .hasBean("bigqueryInsertDelegate")
                    .hasBean("bigqueryLoadDelegate");
            BigqueryProperties properties = context.getBean(BigqueryProperties.class);
            assertThat(properties.isEnabled()).isTrue();
            assertThat(properties.getStringVariableLimit()).isEqualTo(2000);
            assertThat(properties.getDefaultConnection()).isNull();
        });
    }

    @Test
    void everyPropertyOfTheStarterBinds() {
        runner.withPropertyValues(
                        PREFIX + "enabled=true",
                        PREFIX + "default-connection=main",
                        PREFIX + "string-variable-limit=3500")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    BigqueryProperties properties = context.getBean(BigqueryProperties.class);
                    assertThat(properties.getDefaultConnection()).isEqualTo("main");
                    assertThat(properties.getStringVariableLimit()).isEqualTo(3500);
                    assertThat(context.getBean(BigqueryConnectionRegistry.class).stringVariableLimit())
                            .isEqualTo(3500);
                });
    }

    @Test
    void everyPropertyOfAConnectionBinds() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BigqueryAutoConfiguration.class))
                .withPropertyValues(
                        CONN + "project-id=my-project",
                        CONN + "location=EU",
                        CONN + "endpoint=https://bigquery.example.com",
                        CONN + "credentials-file=/secrets/key.json",
                        CONN + "default-dataset=sales",
                        CONN + "queries.monthly=SELECT 1",
                        CONN + "queries.weekly=SELECT 2",
                        CONN + "allow-inline-queries=true",
                        CONN + "allowed-datasets=sales,audit",
                        CONN + "maximum-bytes-billed=123456",
                        CONN + "default-row-limit=10",
                        CONN + "max-row-limit=20",
                        CONN + "max-result-bytes=2048",
                        CONN + "max-insert-rows=7",
                        CONN + "max-insert-bytes=4096",
                        CONN + "job-timeout=30s",
                        CONN + "max-call-duration=45s",
                        CONN + "connect-timeout=3s",
                        CONN + "read-timeout=9s",
                        CONN + "max-retries=5",
                        CONN + "retry-delay=250ms",
                        CONN + "allow-insecure-http=true")
                .run(context -> {
                    // the credentials file is only read when the connection is first used, so the context starts
                    assertThat(context).hasNotFailed();
                    BigqueryConnectionConfig c = context.getBean(BigqueryProperties.class)
                            .getConnections()
                            .get("main");
                    assertThat(c.getProjectId()).isEqualTo("my-project");
                    assertThat(c.getLocation()).isEqualTo("EU");
                    assertThat(c.getEndpoint()).isEqualTo("https://bigquery.example.com");
                    assertThat(c.getCredentialsFile()).isEqualTo("/secrets/key.json");
                    assertThat(c.getDefaultDataset()).isEqualTo("sales");
                    assertThat(c.getQueries())
                            .containsEntry("monthly", "SELECT 1")
                            .containsEntry("weekly", "SELECT 2");
                    assertThat(c.isAllowInlineQueries()).isTrue();
                    assertThat(c.getAllowedDatasets()).containsExactly("sales", "audit");
                    assertThat(c.getMaximumBytesBilled()).isEqualTo(123456L);
                    assertThat(c.getDefaultRowLimit()).isEqualTo(10);
                    assertThat(c.getMaxRowLimit()).isEqualTo(20);
                    assertThat(c.getMaxResultBytes()).isEqualTo(2048L);
                    assertThat(c.getMaxInsertRows()).isEqualTo(7);
                    assertThat(c.getMaxInsertBytes()).isEqualTo(4096L);
                    assertThat(c.getJobTimeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(c.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(c.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(c.getReadTimeout()).isEqualTo(Duration.ofSeconds(9));
                    assertThat(c.getMaxRetries()).isEqualTo(5);
                    assertThat(c.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(c.isAllowInsecureHttp()).isTrue();
                });
    }

    @Test
    void credentialsJsonBindsToo() {
        runner.withPropertyValues(CONN + "anonymous=false", CONN + "endpoint=", CONN + "credentials-json={}")
                .run(context -> assertThat(context)
                        .getBean(BigqueryProperties.class)
                        .satisfies(
                                p -> assertThat(p.getConnections().get("main").getCredentialsJson())
                                        .isEqualTo("{}")));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(BigqueryPlugin.class).doesNotHaveBean(BigqueryConnectionRegistry.class);
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void noConnectionFailsTheStartup() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BigqueryAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("No BigQuery connection configured"));
    }

    @Test
    void anInvalidConnectionFailsTheStartupNamingIt() {
        runner.withPropertyValues(CONN + "max-retries=99")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "BigQuery connection 'main': max-retries must be between 0 and 10, was 99"));
        runner.withPropertyValues(PREFIX + "string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was 4001"));
        runner.withPropertyValues(PREFIX + "default-connection=other")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("other"));
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(BigqueryPlugin.class);
            assertThat(context.getBean(BigqueryPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void closingTheContextClosesTheRegistry() {
        BigqueryConnectionRegistry[] holder = new BigqueryConnectionRegistry[1];
        runner.run(context -> holder[0] = context.getBean(BigqueryConnectionRegistry.class));
        assertThatThrownBy(() -> holder[0].connection("main")).hasMessageContaining("registry is closed");
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            BigqueryPlugin plugin = context.getBean(BigqueryPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("bigquery-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                assertThat(plugin.getRegistry()).isSameAs(context.getBean(BigqueryConnectionRegistry.class));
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

        static final BigqueryPlugin PLUGIN = new BigqueryPlugin();

        @Bean
        BigqueryPlugin bigqueryPlugin() {
            return PLUGIN;
        }
    }
}
