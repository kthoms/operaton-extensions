/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import io.github.kthoms.operaton.plugin.healthprobes.HealthChecks;
import io.github.kthoms.operaton.plugin.healthprobes.HealthProbesPlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * Registers the {@link HealthProbesPlugin} as a process engine plugin bean (Operaton's Spring Boot starter adds
 * every {@link ProcessEnginePlugin} bean to the engine) and one Actuator {@link HealthIndicator} per check. The
 * indicators are named {@code operatonJobExecutor}, {@code operatonDatabase}, {@code operatonDeployments} and
 * {@code operatonFailedJobs}; {@link HealthGroupsEnvironmentPostProcessor} puts them into the liveness and
 * readiness groups.
 */
@AutoConfiguration
@ConditionalOnClass({ProcessEnginePlugin.class, HealthIndicator.class})
@ConditionalOnProperty(prefix = HealthProbesProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(HealthProbesProperties.class)
public class HealthProbesAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public HealthProbesPlugin healthProbesPlugin(HealthProbesProperties properties, Environment environment) {
        HealthProbesPlugin plugin = new HealthProbesPlugin();
        plugin.setDatabaseTimeoutMillis(millis("database-timeout", properties.getDatabaseTimeout(), 1));
        plugin.setCheckTimeoutMillis(millis("check-timeout", properties.getCheckTimeout(), 1));
        plugin.setCacheTtlMillis(millis("cache-ttl", properties.getCacheTtl(), 0));
        Boolean required = properties.getJobExecutorRequired();
        plugin.setJobExecutorRequired(
                required != null
                        ? required
                        : environment.getProperty("operaton.bpm.job-execution.enabled", Boolean.class, true));
        plugin.setFailedJobThreshold(properties.getFailedJobThreshold());
        plugin.setMinimumDeployments(properties.getMinimumDeployments());
        plugin.setRequiredProcessDefinitionKeys(properties.getRequiredProcessDefinitionKeys());
        return plugin;
    }

    @Bean
    public HealthIndicator operatonJobExecutorHealthIndicator(HealthProbesPlugin plugin) {
        return new OperatonHealthIndicator(plugin, HealthChecks.JOB_EXECUTOR);
    }

    @Bean
    public HealthIndicator operatonDatabaseHealthIndicator(HealthProbesPlugin plugin) {
        return new OperatonHealthIndicator(plugin, HealthChecks.DATABASE);
    }

    @Bean
    public HealthIndicator operatonDeploymentsHealthIndicator(HealthProbesPlugin plugin) {
        return new OperatonHealthIndicator(plugin, HealthChecks.DEPLOYMENTS);
    }

    @Bean
    public HealthIndicator operatonFailedJobsHealthIndicator(HealthProbesPlugin plugin) {
        return new OperatonHealthIndicator(plugin, HealthChecks.FAILED_JOBS);
    }

    /** The checks of the {@code liveness} group as one indicator; see {@link OperatonGroupHealthIndicator}. */
    @Bean
    @ConditionalOnProperty(
            prefix = HealthProbesProperties.PREFIX,
            name = "configure-health-groups",
            matchIfMissing = true)
    public HealthIndicator operatonLivenessHealthIndicator(
            HealthProbesPlugin plugin, HealthProbesProperties properties) {
        return new OperatonGroupHealthIndicator(plugin, properties.getLivenessChecks());
    }

    /** The checks of the {@code readiness} group as one indicator; see {@link OperatonGroupHealthIndicator}. */
    @Bean
    @ConditionalOnProperty(
            prefix = HealthProbesProperties.PREFIX,
            name = "configure-health-groups",
            matchIfMissing = true)
    public HealthIndicator operatonReadinessHealthIndicator(
            HealthProbesPlugin plugin, HealthProbesProperties properties) {
        return new OperatonGroupHealthIndicator(plugin, properties.getReadinessChecks());
    }

    private static long millis(String property, java.time.Duration value, long minimumMillis) {
        String name = HealthProbesProperties.PREFIX + "." + property;
        if (value == null) {
            throw new IllegalArgumentException(name + " needs a value");
        }
        long millis = value.toMillis();
        if (millis < minimumMillis || millis > HealthProbesPlugin.MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException(name + " must be between " + minimumMillis + "ms and "
                    + HealthProbesPlugin.MAX_TIMEOUT_MILLIS + "ms, but was " + value);
        }
        return millis;
    }
}
