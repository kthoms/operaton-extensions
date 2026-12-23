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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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

    private static final String SERVICE_ACCOUNT = "{\"type\":\"service_account\"}";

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
    void everyPropertyOfAConnectionBinds(@TempDir Path dir) throws IOException {
        Path key = dir.resolve("key.json");
        Files.writeString(key, SERVICE_ACCOUNT);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BigqueryAutoConfiguration.class))
                .withPropertyValues(
                        CONN + "project-id=my-project",
                        CONN + "location=EU",
                        CONN + "endpoint=https://bigquery.example.com",
                        CONN + "credentials-file=" + key,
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
                        CONN + "max-retry-wait=7s",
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
                    assertThat(c.getCredentialsFile()).isEqualTo(key.toString());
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
                    assertThat(c.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(c.isAllowInsecureHttp()).isTrue();
                });
    }

    @Test
    void credentialsJsonBindsToo() {
        runner.withPropertyValues(
                        CONN + "anonymous=false", CONN + "endpoint=", CONN + "credentials-json=" + SERVICE_ACCOUNT)
                .run(context -> assertThat(context)
                        .getBean(BigqueryProperties.class)
                        .satisfies(
                                p -> assertThat(p.getConnections().get("main").getCredentialsJson())
                                        .isEqualTo(SERVICE_ACCOUNT)));
    }

    @Test
    void aBadCredentialsKeyFailsTheStartup(@TempDir Path dir) throws IOException {
        runner.withPropertyValues(
                        CONN + "anonymous=false",
                        CONN + "endpoint=",
                        CONN + "credentials-file=" + dir.resolve("none.json"))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("BigQuery connection 'main': credentials-file")
                        .hasStackTraceContaining("does not exist"));
        Path wrongType = dir.resolve("wif.json");
        Files.writeString(wrongType, "{\"type\":\"external_account\"}");
        runner.withPropertyValues(CONN + "anonymous=false", CONN + "endpoint=", CONN + "credentials-file=" + wrongType)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("must be a service account key")
                        .hasStackTraceContaining("type 'external_account'"));
    }

    @Test
    void aMaxRetryWaitOutsideItsRangeFailsTheStartup() {
        runner.withPropertyValues(CONN + "max-retry-wait=0s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("BigQuery connection 'main': max-retry-wait must be a positive"));
        runner.withPropertyValues(CONN + "max-retry-wait=6m")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-retry-wait must be at most PT5M"));
    }

    @Test
    void durationsAboveTheirCeilingFailTheStartupAndTheCeilingItselfStarts() {
        runner.withPropertyValues(CONN + "retry-delay=5m", CONN + "job-timeout=24h", CONN + "max-call-duration=24h")
                .run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues(CONN + "retry-delay=301s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("BigQuery connection 'main': retry-delay must be at most PT5M"));
        runner.withPropertyValues(CONN + "job-timeout=86401s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("job-timeout must be at most PT24H"));
        runner.withPropertyValues(CONN + "max-call-duration=86401s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-call-duration must be at most PT24H"));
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
