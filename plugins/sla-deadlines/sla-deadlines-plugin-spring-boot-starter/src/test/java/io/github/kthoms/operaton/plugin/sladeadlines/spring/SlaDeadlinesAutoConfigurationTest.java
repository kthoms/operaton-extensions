/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesPlugin;
import io.github.kthoms.operaton.plugin.sladeadlines.metrics.MicrometerSlaBreachListener;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class SlaDeadlinesAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.plugin.sla-deadlines.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SlaDeadlinesAutoConfiguration.class));

    @Configuration(proxyBeanMethods = false)
    static class RegistryConfig {
        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ListenerConfig {
        static final List<SlaBreach> RECEIVED = new CopyOnWriteArrayList<>();

        @Bean
        SlaBreachListener recordingListener() {
            return RECEIVED::add;
        }
    }

    ProcessEngine engine;

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        if (engine != null) {
            engine.close();
        }
        ListenerConfig.RECEIVED.clear();
    }

    @Test
    void registersThePlugin() {
        runner.run(ctx -> assertThat(ctx).hasSingleBean(SlaDeadlinesPlugin.class));
    }

    @Test
    void enabledFalseKeepsThePluginRegisteredInQuietMode() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(ctx -> {
            assertThat(ctx).hasSingleBean(SlaDeadlinesPlugin.class);
            assertThat(ctx.getBean(SlaDeadlinesPlugin.class).getEnabled()).isFalse();
        });
    }

    @Test
    void bindsTheProperties() {
        runner.withPropertyValues(
                        PREFIX + "log-breaches=false",
                        PREFIX + "metrics-enabled=false",
                        PREFIX + "default-sla.support-ticket=PT4H",
                        PREFIX + "default-sla.order=@office:P1D")
                .run(ctx -> {
                    SlaDeadlinesProperties props = ctx.getBean(SlaDeadlinesProperties.class);
                    assertThat(props.isEnabled()).isTrue();
                    assertThat(props.isLogBreaches()).isFalse();
                    assertThat(props.isMetricsEnabled()).isFalse();
                    assertThat(props.getDefaultSla())
                            .containsOnly(
                                    java.util.Map.entry("support-ticket", "PT4H"),
                                    java.util.Map.entry("order", "@office:P1D"));
                    assertThat(ctx.getBean(SlaDeadlinesPlugin.class).getLogBreaches())
                            .isFalse();
                });
    }

    @Test
    void anInvalidDefaultSlaStopsTheContext() {
        runner.withPropertyValues(PREFIX + "default-sla.support-ticket=4 hours")
                .run(ctx -> assertThat(ctx)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "operaton.extensions.plugin.sla-deadlines.default-sla[support-ticket] is invalid")
                        .hasStackTraceContaining("'4 hours' is not an ISO 8601 duration"));
    }

    @Test
    void countsBreachesInTheRegistryWhenThereIsOne() {
        runner.withUserConfiguration(RegistryConfig.class)
                .run(ctx -> assertThat(ctx).hasSingleBean(MicrometerSlaBreachListener.class));
    }

    @Test
    void registersNoCounterWithoutARegistry() {
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(MicrometerSlaBreachListener.class));
    }

    @Test
    void registersNoCounterWhenMetricsAreSwitchedOff() {
        runner.withUserConfiguration(RegistryConfig.class)
                .withPropertyValues(PREFIX + "metrics-enabled=false")
                .run(ctx -> assertThat(ctx)
                        .hasSingleBean(SlaDeadlinesPlugin.class)
                        .doesNotHaveBean(MicrometerSlaBreachListener.class));
    }

    @Test
    void worksWithoutMicrometerOnTheClasspath() {
        runner.withUserConfiguration(RegistryConfig.class)
                .withClassLoader(new FilteredClassLoader("io.micrometer"))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).hasSingleBean(SlaDeadlinesPlugin.class);
                    assertThat(ctx).doesNotHaveBean(MicrometerSlaBreachListener.class);
                });
    }

    @Test
    void aUserPluginBeanReplacesTheAutoConfiguredOne() {
        SlaDeadlinesPlugin own = new SlaDeadlinesPlugin();
        runner.withBean(SlaDeadlinesPlugin.class, () -> own)
                .run(ctx -> assertThat(ctx.getBean(SlaDeadlinesPlugin.class)).isSameAs(own));
    }

    @Test
    void theAutoConfiguredPluginSchedulesAndDeliversThroughARealEngine() {
        runner.withUserConfiguration(RegistryConfig.class, ListenerConfig.class)
                .withPropertyValues(PREFIX + "default-sla.plain=PT1H")
                .run(ctx -> {
                    Instant t0 = Instant.parse("2026-03-06T10:00:00Z");
                    ClockUtil.setCurrentTime(Date.from(t0));
                    StandaloneInMemProcessEngineConfiguration configuration =
                            new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("starter-test");
                    configuration.setJdbcUrl("jdbc:h2:mem:sla-starter;DB_CLOSE_DELAY=-1");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.getProcessEnginePlugins().add(ctx.getBean(SlaDeadlinesPlugin.class));
                    engine = configuration.buildProcessEngine();
                    engine.getRepositoryService()
                            .createDeployment()
                            .addClasspathResource("processes/ticket.bpmn20.xml")
                            .deploy();

                    String ticket = engine.getRuntimeService()
                            .startProcessInstanceByKey("ticket", "T-1")
                            .getId();
                    String plain = engine.getRuntimeService()
                            .startProcessInstanceByKey("plain", "P-1")
                            .getId();

                    Job taskJob = engine.getManagementService()
                            .createJobQuery()
                            .processInstanceId(ticket)
                            .singleResult();
                    Job defaultJob = engine.getManagementService()
                            .createJobQuery()
                            .messages()
                            .singleResult();
                    assertThat(taskJob.getDuedate().toInstant()).isEqualTo(t0.plus(Duration.ofHours(4)));
                    assertThat(defaultJob.getDuedate().toInstant()).isEqualTo(t0.plus(Duration.ofHours(1)));
                    ClockUtil.setCurrentTime(Date.from(t0.plus(Duration.ofHours(4))));
                    engine.getManagementService().executeJob(taskJob.getId());
                    engine.getManagementService().executeJob(defaultJob.getId());
                    assertThat(ListenerConfig.RECEIVED)
                            .extracting(SlaBreach::businessKey)
                            .containsExactly("T-1", "P-1");
                    assertThat(ctx.getBean(MeterRegistry.class)
                                    .get("operaton.sla.breaches")
                                    .tag("sla", "triage")
                                    .counter()
                                    .count())
                            .isEqualTo(1.0);
                    engine.getRepositoryService()
                            .createDeploymentQuery()
                            .list()
                            .forEach(d -> engine.getRepositoryService().deleteDeployment(d.getId(), true));
                });
    }
}
