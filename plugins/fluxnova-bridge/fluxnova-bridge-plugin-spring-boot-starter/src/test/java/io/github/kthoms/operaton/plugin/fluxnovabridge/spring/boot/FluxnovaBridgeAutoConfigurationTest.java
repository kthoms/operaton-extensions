/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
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
 * Property binding, the switch, the conditional bean and the plugin in a real engine (TEST-11). Add
 * a binding assertion for every property you add to {@link FluxnovaBridgeProperties}.
 */
class FluxnovaBridgeAutoConfigurationTest {

    private static final String PREFIX = FluxnovaBridgeProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FluxnovaBridgeAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FluxnovaBridgePlugin.class).hasBean("fluxnovaBridgePlugin");
            assertThat(context.getBean(FluxnovaBridgeProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(FluxnovaBridgePlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FluxnovaBridgePlugin.class);
            assertThat(context.getBean(FluxnovaBridgeProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FluxnovaBridgePlugin.class);
            assertThat(context.getBean(FluxnovaBridgePlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            FluxnovaBridgePlugin plugin = context.getBean(FluxnovaBridgePlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("fluxnova-bridge-" + UUID.randomUUID());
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

        static final FluxnovaBridgePlugin PLUGIN = new FluxnovaBridgePlugin();

        @Bean
        FluxnovaBridgePlugin fluxnovaBridgePlugin() {
            return PLUGIN;
        }
    }
}
