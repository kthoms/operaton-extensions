/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.healthprobes.HealthProbesPlugin;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class HealthProbesAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(HealthProbesAutoConfiguration.class));

    @Test
    void registersThePluginAndOneIndicatorPerCheck() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(HealthProbesPlugin.class);
            assertThat(ctx.getBeansOfType(HealthIndicator.class))
                    .containsOnlyKeys(
                            "operatonJobExecutorHealthIndicator",
                            "operatonDatabaseHealthIndicator",
                            "operatonDeploymentsHealthIndicator",
                            "operatonFailedJobsHealthIndicator",
                            "operatonLivenessHealthIndicator",
                            "operatonReadinessHealthIndicator");
        });
    }

    @Test
    void indicatorsAreDownUntilTheEngineIsBuilt() {
        runner.run(ctx -> ctx.getBeansOfType(HealthIndicator.class).values().forEach(indicator -> {
            var health = indicator.health();
            assertThat(health.getStatus().getCode()).isEqualTo("DOWN");
            assertThat(health.getDetails()).containsEntry("detail", "the process engine has not started yet");
        }));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues("operaton.extensions.plugin.health-probes.enabled=false")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(HealthProbesPlugin.class);
                    assertThat(ctx).doesNotHaveBean(HealthIndicator.class);
                });
    }

    @Test
    void bindsThePropertiesOntoThePlugin() {
        runner.withPropertyValues(
                        "operaton.extensions.plugin.health-probes.database-timeout=1500ms",
                        "operaton.extensions.plugin.health-probes.check-timeout=3s",
                        "operaton.extensions.plugin.health-probes.job-executor-required=false",
                        "operaton.extensions.plugin.health-probes.cache-ttl=250ms",
                        "operaton.extensions.plugin.health-probes.failed-job-threshold=7",
                        "operaton.extensions.plugin.health-probes.minimum-deployments=2",
                        "operaton.extensions.plugin.health-probes.required-process-definition-keys=order,invoice")
                .run(ctx -> {
                    HealthProbesPlugin plugin = ctx.getBean(HealthProbesPlugin.class);
                    assertThat(plugin.getDatabaseTimeoutMillis()).isEqualTo(1500);
                    assertThat(plugin.getCheckTimeoutMillis()).isEqualTo(3000);
                    assertThat(plugin.getJobExecutorRequired()).isFalse();
                    assertThat(plugin.getCacheTtlMillis()).isEqualTo(250);
                    assertThat(plugin.getFailedJobThreshold()).isEqualTo(7);
                    assertThat(plugin.getMinimumDeployments()).isEqualTo(2);
                    assertThat(plugin.getRequiredProcessDefinitionKeys()).containsExactly("order", "invoice");
                });
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        runner.run(ctx -> {
            HealthProbesPlugin plugin = ctx.getBean(HealthProbesPlugin.class);
            assertThat(plugin.getDatabaseTimeoutMillis()).isEqualTo(2000);
            assertThat(plugin.getCheckTimeoutMillis()).isEqualTo(2000);
            assertThat(plugin.getJobExecutorRequired()).isTrue();
            assertThat(plugin.getCacheTtlMillis()).isEqualTo(5000);
            assertThat(plugin.getFailedJobThreshold()).isEqualTo(100);
            assertThat(plugin.getMinimumDeployments()).isZero();
            assertThat(plugin.getRequiredProcessDefinitionKeys()).isEmpty();
        });
    }

    @Test
    void theJobExecutorIsRequiredUnlessJobExecutionIsDisabledOrTheApplicationSaysOtherwise() {
        runner.withPropertyValues("operaton.bpm.job-execution.enabled=false")
                .run(ctx -> assertThat(ctx.getBean(HealthProbesPlugin.class).getJobExecutorRequired())
                        .isFalse());
        runner.withPropertyValues(
                        "operaton.bpm.job-execution.enabled=false",
                        "operaton.extensions.plugin.health-probes.job-executor-required=true")
                .run(ctx -> assertThat(ctx.getBean(HealthProbesPlugin.class).getJobExecutorRequired())
                        .isTrue());
    }

    @Test
    void outOfRangeTimeoutsStopTheApplicationNamingTheStarterProperty() {
        for (String value : new String[] {"0ms", "500us", "61s"}) {
            for (String property : new String[] {"database-timeout", "check-timeout"}) {
                runner.withPropertyValues("operaton.extensions.plugin.health-probes." + property + "=" + value)
                        .run(ctx -> {
                            assertThat(ctx).hasFailed();
                            assertThat(ctx.getStartupFailure())
                                    .hasStackTraceContaining("operaton.extensions.plugin.health-probes." + property);
                        });
            }
        }
        runner.withPropertyValues("operaton.extensions.plugin.health-probes.cache-ttl=61s")
                .run(ctx -> assertThat(ctx.getStartupFailure())
                        .hasStackTraceContaining("operaton.extensions.plugin.health-probes.cache-ttl"));
        runner.withPropertyValues("operaton.extensions.plugin.health-probes.cache-ttl=0s")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void theGroupIndicatorsAreNotRegisteredWhenTheGroupsAreNotConfigured() {
        runner.withPropertyValues("operaton.extensions.plugin.health-probes.configure-health-groups=false")
                .run(ctx -> assertThat(ctx.getBeansOfType(HealthIndicator.class))
                        .containsOnlyKeys(
                                "operatonJobExecutorHealthIndicator",
                                "operatonDatabaseHealthIndicator",
                                "operatonDeploymentsHealthIndicator",
                                "operatonFailedJobsHealthIndicator"));
    }
}
