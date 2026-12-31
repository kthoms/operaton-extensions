/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.archive.ArchivePlugin;
import io.github.kthoms.operaton.connector.archive.service.ArchiveSettings;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorResponse;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Property binding, the switch, the conditional beans and the plugin in a real engine (TEST-11). */
class ArchiveConnectorAutoConfigurationTest {

    private static final String PREFIX = ArchiveConnectorProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ArchiveConnectorAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ArchivePlugin.class).hasBean("archivePlugin");
            assertThat(context.getBean(ArchiveConnectorProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void theDefaultsAreThePluginsAndTheDelegatesAreBeans() {
        runner.run(context -> {
            ArchivePlugin plugin = context.getBean(ArchivePlugin.class);
            ArchiveSettings settings = plugin.getService().settings();
            assertThat(settings).isEqualTo(ArchiveSettings.defaults());
            assertThat(context.getBean(ArchivePlugin.CREATE_BEAN)).isSameAs(plugin.getCreateDelegate());
            assertThat(context.getBean(ArchivePlugin.EXTRACT_BEAN)).isSameAs(plugin.getExtractDelegate());
            assertThat(context.getBean(ArchivePlugin.LIST_BEAN)).isSameAs(plugin.getListDelegate());
        });
    }

    @Test
    void everyPropertyBindsOntoThePlugin() {
        runner.withPropertyValues(
                        PREFIX + "max-archive-size=2MB",
                        PREFIX + "max-entries=12",
                        PREFIX + "max-entry-size=3KB",
                        PREFIX + "max-total-size=4MB",
                        PREFIX + "max-compression-ratio=250",
                        PREFIX + "parse-timeout=2m",
                        PREFIX + "max-concurrent-parses=7")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ArchiveSettings settings =
                            context.getBean(ArchivePlugin.class).getService().settings();
                    assertThat(settings.maxArchiveBytes()).isEqualTo(2L * 1024 * 1024);
                    assertThat(settings.maxEntries()).isEqualTo(12);
                    assertThat(settings.maxEntryBytes()).isEqualTo(3L * 1024);
                    assertThat(settings.maxTotalBytes()).isEqualTo(4L * 1024 * 1024);
                    assertThat(settings.maxCompressionRatio()).isEqualTo(250);
                    assertThat(settings.parseTimeoutMillis()).isEqualTo(120_000);
                    assertThat(settings.maxConcurrentParses()).isEqualTo(7);
                });
    }

    @Test
    void aBareParseTimeoutIsMillisecondsAndAHugeOneSaturates() {
        runner.withPropertyValues(PREFIX + "parse-timeout=1500")
                .run(context -> assertThat(context.getBean(ArchivePlugin.class)
                                .getService()
                                .settings()
                                .parseTimeoutMillis())
                        .isEqualTo(1500));
        assertThat(ArchiveConnectorProperties.millis(java.time.Duration.ofSeconds(Long.MAX_VALUE)))
                .isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void anInvalidLimitFailsTheStartupNamingTheProperty() {
        runner.withPropertyValues(PREFIX + "max-entries=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-entries of the archive connector must be at least 1, got 0"));
        runner.withPropertyValues(PREFIX + "parse-timeout=0s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "parse-timeout must be at least 1 ms"));
        runner.withPropertyValues(PREFIX + "max-total-size=lots")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "max-total-size"));
    }

    @Test
    void maxConcurrentParsesIsBoundedTo1000() {
        runner.withPropertyValues(PREFIX + "max-concurrent-parses=1000").run(context -> {
            assertThat(context).hasNotFailed();
            ArchivePlugin plugin = context.getBean(ArchivePlugin.class);
            assertThat(plugin.getService().settings().maxConcurrentParses()).isEqualTo(1000);
            plugin.close();
        });
        for (String tooMany : new String[] {"1001", String.valueOf(Integer.MAX_VALUE)}) {
            runner.withPropertyValues(PREFIX + "max-concurrent-parses=" + tooMany)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(
                                    "max-concurrent-parses of the archive connector must be at most 1000, got "
                                            + tooMany));
        }
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ArchivePlugin.class);
            assertThat(context).doesNotHaveBean(ArchivePlugin.EXTRACT_BEAN);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ArchivePlugin.class);
            assertThat(context.getBean(ArchiveConnectorProperties.class).isEnabled())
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
            assertThat(context).hasSingleBean(ArchivePlugin.class);
            assertThat(context.getBean(ArchivePlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            ArchivePlugin plugin = context.getBean(ArchivePlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("archive-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .endsWith(plugin);
                // the auto-configured plugin wired the connectors: create and list a real archive
                ConnectorRequest<?> create =
                        Connectors.getConnector("archive-create").createRequest();
                create.setRequestParameter("format", "ZIP");
                create.setRequestParameter(
                        "files", java.util.Map.of("hello.txt", "Hello".getBytes(StandardCharsets.UTF_8)));
                ConnectorResponse created = create.execute();
                ConnectorRequest<?> list =
                        Connectors.getConnector("archive-list").createRequest();
                list.setRequestParameter("archive", created.getResponseParameter("archive"));
                ConnectorResponse listed = list.execute();
                assertThat((Integer) listed.getResponseParameter("entryCount")).isEqualTo(1);
                assertThat((Long) listed.getResponseParameter("totalSize")).isEqualTo(5L);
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
                plugin.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final ArchivePlugin PLUGIN = new ArchivePlugin();

        @Bean
        ArchivePlugin archivePlugin() {
            return PLUGIN;
        }
    }
}
