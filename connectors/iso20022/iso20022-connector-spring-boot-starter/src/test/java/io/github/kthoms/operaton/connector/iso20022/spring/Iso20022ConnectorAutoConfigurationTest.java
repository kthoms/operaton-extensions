/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.iso20022.Iso20022ConnectorPlugin;
import io.github.kthoms.operaton.connector.iso20022.connector.Iso20022Delegate;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import io.github.kthoms.operaton.connector.iso20022.message.Settings;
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
import org.springframework.util.unit.DataSize;

/** Property binding, the switch, the conditional beans and the plugin in a real engine (TEST-11). */
class Iso20022ConnectorAutoConfigurationTest {

    private static final String PREFIX = Iso20022ConnectorProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(Iso20022ConnectorAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Iso20022ConnectorPlugin.class).hasBean("iso20022Plugin");
            assertThat(context.getBean(Iso20022ConnectorProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context.getBean("iso20022")).isInstanceOf(Iso20022Delegate.class);
            assertThat(context.getBean(Iso20022Service.class).settings()).isEqualTo(Settings.defaults());
        });
    }

    @Test
    void everyPropertyIsBoundOntoTheServiceSettings() {
        runner.withPropertyValues(
                        PREFIX + "max-document-size=2MB",
                        PREFIX + "max-xml-depth=12",
                        PREFIX + "max-xml-elements=345",
                        PREFIX + "max-entries=67",
                        PREFIX + "max-payments=89")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(Iso20022Service.class).settings())
                            .isEqualTo(new Settings(2L * 1024 * 1024, 12, 345, 67, 89));
                    Iso20022ConnectorProperties properties = context.getBean(Iso20022ConnectorProperties.class);
                    assertThat(properties.getMaxDocumentSize()).isEqualTo(DataSize.ofMegabytes(2));
                    assertThat(properties.getMaxXmlDepth()).isEqualTo(12);
                    assertThat(properties.getMaxXmlElements()).isEqualTo(345);
                    assertThat(properties.getMaxEntries()).isEqualTo(67);
                    assertThat(properties.getMaxPayments()).isEqualTo(89);
                });
    }

    @Test
    void anInvalidLimitStopsTheStartupNamingTheLimit() {
        runner.withPropertyValues(PREFIX + "max-entries=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxEntries"));
        runner.withPropertyValues(PREFIX + "max-xml-depth=2")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxXmlDepth"));
    }

    @Test
    void theConfiguredServiceReadsAStatementWithTheJaxbOfTheSpringBootClasspath() throws java.io.IOException {
        runner.run(context -> {
            Iso20022Service service = context.getBean(Iso20022Service.class);
            byte[] statement = getClass().getResourceAsStream("/camt053.xml").readAllBytes();
            assertThat(service.readStatement(statement).entries().get(0))
                    .containsEntry("endToEndId", "INV-1")
                    .containsEntry("amount", new java.math.BigDecimal("10.00"));
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(Iso20022ConnectorPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Iso20022ConnectorPlugin.class);
            assertThat(context.getBean(Iso20022ConnectorProperties.class).isEnabled())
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
            assertThat(context).hasSingleBean(Iso20022ConnectorPlugin.class);
            assertThat(context.getBean(Iso20022ConnectorPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            Iso20022ConnectorPlugin plugin = context.getBean(Iso20022ConnectorPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("iso20022-" + UUID.randomUUID());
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

        static final Iso20022ConnectorPlugin PLUGIN = new Iso20022ConnectorPlugin();

        @Bean
        Iso20022ConnectorPlugin iso20022Plugin() {
            return PLUGIN;
        }
    }
}
