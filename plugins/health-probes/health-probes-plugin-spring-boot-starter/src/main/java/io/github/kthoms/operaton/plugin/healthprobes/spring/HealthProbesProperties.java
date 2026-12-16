/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.health-probes.*}; mapped one to one onto the plugin and the health groups. */
@ConfigurationProperties(prefix = HealthProbesProperties.PREFIX)
public class HealthProbesProperties {

    public static final String PREFIX = "operaton.extensions.plugin.health-probes";

    /** Register the plugin and the health indicators at all. */
    private boolean enabled = true;

    /** Add the checks to the Actuator health groups liveness and readiness (and enable the probes). */
    private boolean configureHealthGroups = true;

    /** Time-out of the checks that query the database (database, deployments, failedJobs), 1ms to 60s. */
    private Duration databaseTimeout = Duration.ofSeconds(2);

    /** Time-out of the jobExecutor check, 1ms to 60s. */
    private Duration checkTimeout = Duration.ofSeconds(2);

    /**
     * The jobExecutor check is DOWN while the job executor is not running; false on a node that does not execute jobs.
     * Default: operaton.bpm.job-execution.enabled.
     */
    private Boolean jobExecutorRequired;

    /** How long the results of the database checks are reused; 0 queries on every probe, at most 60s. */
    private Duration cacheTtl = Duration.ofSeconds(5);

    /** The failedJobs check is DOWN when more jobs than this have no retries left. */
    private long failedJobThreshold = 100;

    /** The deployments check is DOWN when fewer deployments than this exist. */
    private int minimumDeployments = 0;

    /** The deployments check is DOWN when one of these process definition keys is not deployed. */
    private List<String> requiredProcessDefinitionKeys = new ArrayList<>();

    /** Checks in the liveness group: jobExecutor, database, deployments, failedJobs. */
    private List<String> livenessChecks = new ArrayList<>(List.of("jobExecutor"));

    /** Checks in the readiness group: jobExecutor, database, deployments, failedJobs. */
    private List<String> readinessChecks = new ArrayList<>(List.of("jobExecutor", "database", "deployments"));

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isConfigureHealthGroups() {
        return configureHealthGroups;
    }

    public void setConfigureHealthGroups(boolean configureHealthGroups) {
        this.configureHealthGroups = configureHealthGroups;
    }

    public Duration getDatabaseTimeout() {
        return databaseTimeout;
    }

    public void setDatabaseTimeout(Duration databaseTimeout) {
        this.databaseTimeout = databaseTimeout;
    }

    public Duration getCheckTimeout() {
        return checkTimeout;
    }

    public void setCheckTimeout(Duration checkTimeout) {
        this.checkTimeout = checkTimeout;
    }

    public Boolean getJobExecutorRequired() {
        return jobExecutorRequired;
    }

    public void setJobExecutorRequired(Boolean jobExecutorRequired) {
        this.jobExecutorRequired = jobExecutorRequired;
    }

    public Duration getCacheTtl() {
        return cacheTtl;
    }

    public void setCacheTtl(Duration cacheTtl) {
        this.cacheTtl = cacheTtl;
    }

    public long getFailedJobThreshold() {
        return failedJobThreshold;
    }

    public void setFailedJobThreshold(long failedJobThreshold) {
        this.failedJobThreshold = failedJobThreshold;
    }

    public int getMinimumDeployments() {
        return minimumDeployments;
    }

    public void setMinimumDeployments(int minimumDeployments) {
        this.minimumDeployments = minimumDeployments;
    }

    public List<String> getRequiredProcessDefinitionKeys() {
        return requiredProcessDefinitionKeys;
    }

    public void setRequiredProcessDefinitionKeys(List<String> requiredProcessDefinitionKeys) {
        this.requiredProcessDefinitionKeys = requiredProcessDefinitionKeys;
    }

    public List<String> getLivenessChecks() {
        return livenessChecks;
    }

    public void setLivenessChecks(List<String> livenessChecks) {
        this.livenessChecks = livenessChecks;
    }

    public List<String> getReadinessChecks() {
        return readinessChecks;
    }

    public void setReadinessChecks(List<String> readinessChecks) {
        this.readinessChecks = readinessChecks;
    }
}
