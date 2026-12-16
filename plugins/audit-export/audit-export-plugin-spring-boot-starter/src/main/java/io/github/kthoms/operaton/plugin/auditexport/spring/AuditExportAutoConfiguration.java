/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.spring;

import io.github.kthoms.operaton.plugin.auditexport.AuditExportPlugin;
import java.util.Map;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link AuditExportPlugin} as a bean; the Operaton Spring Boot starter adds every
 * {@code ProcessEnginePlugin} bean to the engine. Without a receiver ({@code http.url} or {@code syslog.host}) the
 * engine fails to start; set {@code operaton.extensions.plugin.audit-export.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(AuditExportPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.audit-export",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(AuditExportProperties.class)
public class AuditExportAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public AuditExportPlugin auditExportPlugin(AuditExportProperties p) {
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setSinkType(p.getSink());
        plugin.setFormat(p.getFormat());
        plugin.setCursorName(p.getCursorName());
        plugin.setInitialPosition(p.getInitialPosition());
        plugin.setPollIntervalMillis(p.getPollInterval().toMillis());
        plugin.setCommitLagMillis(p.getCommitLag().toMillis());
        plugin.setOverlapMillis(p.getOverlap().toMillis());
        plugin.setAuditHorizonMillis(p.getAuditHorizon().toMillis());
        plugin.setBacklogAlarmMillis(
                p.getBacklogAlarm() == null ? 0 : p.getBacklogAlarm().toMillis());
        plugin.setBatchSize(p.getBatchSize());
        plugin.setMaxBackoffMillis(p.getMaxBackoff().toMillis());
        plugin.setEntityTypesCsv(String.join(",", p.getEntityTypes()));
        plugin.setCategoriesCsv(String.join(",", p.getCategories()));
        plugin.setIncludeValues(p.isIncludeValues());
        plugin.setExporterUserId(p.getExporterUserId());
        plugin.setCefDeviceVersion(p.getCefDeviceVersion());
        AuditExportProperties.Http http = p.getHttp();
        plugin.setHttpUrl(http.getUrl());
        plugin.setAllowInsecureHttp(http.isAllowInsecureHttp());
        plugin.setHttpAuthorization(http.getAuthorization());
        plugin.setHttpHeaders(Map.copyOf(http.getHeaders()));
        plugin.setHttpTimeoutMillis((int) http.getTimeout().toMillis());
        AuditExportProperties.Syslog s = p.getSyslog();
        plugin.setSyslogHost(s.getHost());
        plugin.setSyslogPort(s.getPort());
        plugin.setSyslogFacility(s.getFacility());
        plugin.setSyslogSeverity(s.getSeverity());
        plugin.setSyslogAppName(s.getAppName());
        plugin.setSyslogHostname(s.getHostname());
        plugin.setSyslogTcpFraming(s.getTcpFraming());
        plugin.setSyslogTimeoutMillis((int) s.getTimeout().toMillis());
        plugin.setSyslogMaxMessageBytes(s.getMaxMessageBytes());
        return plugin;
    }
}
