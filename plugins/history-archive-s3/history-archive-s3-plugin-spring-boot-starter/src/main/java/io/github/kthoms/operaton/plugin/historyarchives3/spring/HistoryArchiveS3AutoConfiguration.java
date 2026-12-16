/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.spring;

import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchive;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveS3Plugin;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link HistoryArchiveS3Plugin} as a process engine plugin bean (the Operaton Spring
 * Boot starter picks up every {@code ProcessEnginePlugin} bean) and exposes the {@link HistoryArchive}
 * of the running engine as a bean. Invalid configuration fails the application context at startup.
 * Mapping only; no logic.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(HistoryArchiveS3Plugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.history-archive-s3",
        name = "enabled",
        matchIfMissing = true)
@EnableConfigurationProperties(HistoryArchiveS3Properties.class)
public class HistoryArchiveS3AutoConfiguration {

    /** The plugin bean, configured from the properties; closed with the application context. */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public HistoryArchiveS3Plugin historyArchiveS3Plugin(HistoryArchiveS3Properties properties) {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket(properties.getBucket());
        plugin.setPrefix(properties.getPrefix());
        plugin.setEndpoint(properties.getEndpoint());
        plugin.setAllowInsecureHttp(properties.isAllowInsecureHttp());
        plugin.setRegion(properties.getRegion());
        plugin.setAccessKey(properties.getAccessKey());
        plugin.setSecretKey(properties.getSecretKey());
        plugin.setSessionToken(properties.getSessionToken());
        if (properties.getPathStyleAccess() != null) {
            plugin.setPathStyleAccess(properties.getPathStyleAccess());
        }
        plugin.setConnectTimeout(properties.getConnectTimeout().toString());
        plugin.setSocketTimeout(properties.getSocketTimeout().toString());
        plugin.setCompression(
                properties.getCompression() == null
                        ? null
                        : properties.getCompression().name());
        plugin.setParts(commaSeparated("parts", properties.getParts()));
        plugin.setOverwrite(properties.isOverwrite());
        plugin.setVerifyBucketOnStart(properties.isVerifyBucketOnStart());
        plugin.setInstancesPerJob(properties.getInstancesPerJob());
        plugin.setJobsPerSeed(properties.getJobsPerSeed());
        plugin.setSweepInterval(
                properties.getSweepInterval() == null
                        ? null
                        : properties.getSweepInterval().toString());
        plugin.setSweepMinAge(properties.getSweepMinAge().toString());
        plugin.setSweepStartFrom(properties.getSweepStartFrom().toString());
        plugin.setSweepMaxInstances(properties.getSweepMaxInstances());
        plugin.setSweepProcessDefinitionKeys(
                commaSeparated("sweep-process-definition-keys", properties.getSweepProcessDefinitionKeys()));
        plugin.setSweepTenantIds(commaSeparated("sweep-tenant-ids", properties.getSweepTenantIds()));
        plugin.setBatchHistoryTimeToLive(properties.getBatchHistoryTimeToLive());
        plugin.setIncidentMessageLimit(properties.getIncidentMessageLimit());
        plugin.setMaxArchiveSize(properties.getMaxArchiveSize().toBytes());
        plugin.validate();
        return plugin;
    }

    /**
     * The plugin takes lists as comma-separated strings (so that bpm-platform.xml can set them): an
     * element that contains a comma cannot be passed on and fails the start instead of being split.
     * {@code null} stays {@code null}, which the plugin's validation judges.
     */
    static String commaSeparated(String property, Collection<?> values) {
        if (values == null) {
            return null;
        }
        List<String> elements = new ArrayList<>();
        for (Object value : values) {
            String element = value instanceof Enum<?> constant ? constant.name() : String.valueOf(value);
            if (element.contains(",")) {
                throw new IllegalArgumentException("operaton.extensions.plugin.history-archive-s3." + property
                        + " has the element '" + element + "', which contains a comma");
            }
            elements.add(element);
        }
        return String.join(",", elements);
    }

    /** The archive of the running engine; created once the engine (and so the plugin) is built. */
    @Bean
    @ConditionalOnBean(ProcessEngine.class)
    @ConditionalOnMissingBean
    public HistoryArchive historyArchive(HistoryArchiveS3Plugin plugin, ProcessEngine processEngine) {
        // the engine bean exists, so its plugins have run postProcessEngineBuild
        return plugin.getArchive();
    }
}
