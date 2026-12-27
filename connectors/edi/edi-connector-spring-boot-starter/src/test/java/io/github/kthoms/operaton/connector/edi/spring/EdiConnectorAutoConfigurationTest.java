/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.edi.EdiConnectorPlugin;
import io.github.kthoms.operaton.connector.edi.connector.EdiDelegate;
import io.github.kthoms.operaton.connector.edi.message.EdiService;
import io.github.kthoms.operaton.connector.edi.message.Settings;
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
class EdiConnectorAutoConfigurationTest {

    private static final String PREFIX = EdiConnectorProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EdiConnectorAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EdiConnectorPlugin.class).hasBean("ediPlugin");
            assertThat(context.getBean(EdiConnectorProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context.getBean("edi")).isInstanceOf(EdiDelegate.class);
            assertThat(context.getBean(EdiService.class).settings()).isEqualTo(Settings.defaults());
        });
    }

    @Test
    void everyPropertyIsBoundOntoTheServiceSettings() {
        runner.withPropertyValues(
                        PREFIX + "max-document-size=2MB",
                        PREFIX + "max-segments=345",
                        PREFIX + "max-errors=67",
                        PREFIX + "max-elements-per-segment=89")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EdiService.class).settings())
                            .isEqualTo(new Settings(2L * 1024 * 1024, 345, 67, 89));
                    EdiConnectorProperties properties = context.getBean(EdiConnectorProperties.class);
                    assertThat(properties.getMaxDocumentSize()).isEqualTo(DataSize.ofMegabytes(2));
                    assertThat(properties.getMaxSegments()).isEqualTo(345);
                    assertThat(properties.getMaxErrors()).isEqualTo(67);
                    assertThat(properties.getMaxElementsPerSegment()).isEqualTo(89);
                });
    }

    @Test
    void anInvalidLimitStopsTheStartupNamingTheLimit() {
        runner.withPropertyValues(PREFIX + "max-segments=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxSegments"));
        runner.withPropertyValues(PREFIX + "max-errors=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxErrors"));
        runner.withPropertyValues(PREFIX + "max-elements-per-segment=0")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("maxElementsPerSegment"));
    }

    @Test
    void aDocumentSizeOutsideTheSupportedRangeStopsTheStartupNamingTheLimit() {
        // 0 is below the minimum, 2GB is above the largest array the engine can hold (Integer.MAX_VALUE - 8)
        for (String size : new String[] {"0B", "2GB"}) {
            runner.withPropertyValues(PREFIX + "max-document-size=" + size)
                    .run(context -> assertThat(context)
                            .as(size)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("maxDocumentBytes"));
        }
    }

    @Test
    void theConfiguredServiceParsesAnInterchangeOnTheSpringBootClasspath() {
        runner.run(context -> {
            EdiService service = context.getBean(EdiService.class);
            String order =
                    "UNA:+.? 'UNB+UNOC:3+SENDER:14+RECEIVER:14+261224:0830+IC1'UNH+1+ORDERS:D:96A:UN'BGM+220+PO1+9'UNT+3+1'UNZ+1+IC1'";
            EdiService.Parsed parsed = service.parse(
                    order.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    java.nio.charset.StandardCharsets.UTF_8,
                    null,
                    true,
                    true);
            assertThat(parsed.interchanges()).hasSize(1);
            assertThat(parsed.interchanges().get(0)).containsEntry("controlNumber", "IC1");
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(EdiConnectorPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EdiConnectorPlugin.class);
            assertThat(context.getBean(EdiConnectorProperties.class).isEnabled())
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
            assertThat(context).hasSingleBean(EdiConnectorPlugin.class);
            assertThat(context.getBean(EdiConnectorPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            EdiConnectorPlugin plugin = context.getBean(EdiConnectorPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("edi-" + UUID.randomUUID());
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

        static final EdiConnectorPlugin PLUGIN = new EdiConnectorPlugin();

        @Bean
        EdiConnectorPlugin ediPlugin() {
            return PLUGIN;
        }
    }
}
