/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbException;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbInstance;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbPlugin;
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
 * Property binding of every property, the switch, the conditional bean, the startup failures and the plugin in a
 * real engine (TEST-11).
 */
class InfluxdbAutoConfigurationTest {

    private static final String PREFIX = InfluxdbProperties.PREFIX + ".";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(InfluxdbAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(InfluxdbPlugin.class).hasBean("influxdbPlugin");
            assertThat(context.getBean(InfluxdbProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(InfluxdbPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(InfluxdbPlugin.class);
            assertThat(context.getBean(InfluxdbProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void closingTheContextClosesThePlugin() {
        InfluxdbPlugin[] plugin = new InfluxdbPlugin[1];
        runner.withPropertyValues(CONNECTION).run(context -> {
            assertThat(context).hasNotFailed();
            plugin[0] = context.getBean(InfluxdbPlugin.class);
            plugin[0].preInit(null);
            assertThat(plugin[0].getRegistry()).isNotNull();
        });
        // the runner closed the context after the callback: Spring called close() on the plugin bean
        assertThatThrownBy(plugin[0]::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(InfluxdbPlugin.class);
            assertThat(context.getBean(InfluxdbPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    private static final String[] CONNECTION = {
        PREFIX + "connections.default.url=http://127.0.0.1:8086",
        PREFIX + "connections.default.token=starter-throwaway-token-0123456789",
        PREFIX + "connections.default.org=plant"
    };

    @Test
    void bindsEveryPropertyOfAConnection() {
        runner.withPropertyValues(CONNECTION)
                .withPropertyValues(
                        PREFIX + "string-variable-limit=4000",
                        PREFIX + "connections.default.bucket=sensors",
                        PREFIX + "connections.default.connect-timeout=3s",
                        PREFIX + "connections.default.request-timeout=PT45S",
                        PREFIX + "connections.default.max-response-bytes=2048",
                        PREFIX + "connections.default.max-rows=7",
                        PREFIX + "connections.default.max-points=8",
                        PREFIX + "connections.default.max-write-bytes=4096",
                        PREFIX + "connections.default.allow-insecure-http=true",
                        PREFIX + "connections.default.ca-certificate-file=/etc/ssl/ca.pem",
                        PREFIX + "connections.other.url=https://influx.example.org",
                        PREFIX + "connections.other.token=second-throwaway-token-0123456789",
                        PREFIX + "connections.other.org=lab")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    InfluxdbProperties properties = context.getBean(InfluxdbProperties.class);
                    assertThat(properties.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(properties.getConnections()).containsOnlyKeys("default", "other");
                    InfluxdbInstance instance = properties.getConnections().get("default");
                    assertThat(instance.getUrl()).isEqualTo("http://127.0.0.1:8086");
                    assertThat(instance.getOrg()).isEqualTo("plant");
                    assertThat(instance.getBucket()).isEqualTo("sensors");
                    assertThat(instance.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(instance.getRequestTimeout()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(instance.getMaxResponseBytes()).isEqualTo(2048);
                    assertThat(instance.getMaxRows()).isEqualTo(7);
                    assertThat(instance.getMaxPoints()).isEqualTo(8);
                    assertThat(instance.getMaxWriteBytes()).isEqualTo(4096);
                    assertThat(instance.isAllowInsecureHttp()).isTrue();
                    assertThat(instance.getCaCertificateFile()).isEqualTo("/etc/ssl/ca.pem");
                    assertThat(properties.getConnections().get("other").getOrg())
                            .isEqualTo("lab");
                });
    }

    @Test
    void aValueOfTheWrongTypeFailsTheStartupNamingTheProperty() {
        runner.withPropertyValues(CONNECTION)
                .withPropertyValues(PREFIX + "connections.default.max-rows=many")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("connections.default.max-rows"));
    }

    @Test
    void anInvalidSettingStopsTheEngineStart() {
        runner.withPropertyValues(CONNECTION)
                .withPropertyValues(PREFIX + "string-variable-limit=4001")
                .run(context -> {
                    InfluxdbPlugin plugin = context.getBean(InfluxdbPlugin.class);
                    ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("influxdb-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
                    configuration.getProcessEnginePlugins().add(plugin);
                    assertThatThrownBy(configuration::buildProcessEngine)
                            .isInstanceOf(InfluxdbException.class)
                            .hasMessageContaining("string-variable-limit");
                });
    }

    @Test
    void anEngineWithoutAnyConnectionRefusesToStart() {
        runner.run(context -> {
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("influxdb-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(context.getBean(InfluxdbPlugin.class));
            assertThatThrownBy(configuration::buildProcessEngine)
                    .isInstanceOf(InfluxdbException.class)
                    .hasMessageContaining("No InfluxDB connection");
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.withPropertyValues(CONNECTION).run(context -> {
            InfluxdbPlugin plugin = context.getBean(InfluxdbPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("influxdb-" + UUID.randomUUID());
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

        static final InfluxdbPlugin PLUGIN = new InfluxdbPlugin();

        @Bean
        InfluxdbPlugin influxdbPlugin() {
            return PLUGIN;
        }
    }
}
