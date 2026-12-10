/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.auditexport.AuditExportPlugin;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuditExportAutoConfigurationTest {

    private static final String P = "operaton.extensions.plugin.audit-export.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AuditExportAutoConfiguration.class));

    @Test
    void registersThePluginWithTheBoundProperties() {
        runner.withPropertyValues(
                        P + "sink=syslog-tcp",
                        P + "format=cef",
                        P + "cursor-name=siem-a",
                        P + "initial-position=oldest",
                        P + "poll-interval=2s",
                        P + "commit-lag=PT3S",
                        P + "overlap=15m",
                        P + "audit-horizon=6h",
                        P + "backlog-alarm=2h",
                        P + "batch-size=100",
                        P + "max-backoff=1m",
                        P + "entity-types=Authorization,User",
                        P + "categories=Admin",
                        P + "include-values=false",
                        P + "http.url=https://siem.example.org/ingest",
                        P + "http.authorization=Bearer t",
                        P + "http.headers.X-Tenant=acme",
                        P + "http.timeout=3s",
                        P + "syslog.host=syslog.example.org",
                        P + "syslog.port=6514",
                        P + "syslog.facility=10",
                        P + "syslog.severity=4",
                        P + "syslog.app-name=ops",
                        P + "syslog.hostname=node-9",
                        P + "syslog.tcp-framing=newline",
                        P + "syslog.timeout=4s",
                        P + "syslog.max-message-bytes=4096")
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditExportPlugin.class);
                    AuditExportPlugin plugin = context.getBean(AuditExportPlugin.class);
                    assertThat(plugin.getSinkType()).isEqualTo("syslog-tcp");
                    assertThat(plugin.getFormat()).isEqualTo("cef");
                    assertThat(plugin.getCursorName()).isEqualTo("siem-a");
                    assertThat(plugin.getInitialPosition()).isEqualTo("oldest");
                    assertThat(plugin.getPollIntervalMillis()).isEqualTo(2000);
                    assertThat(plugin.getCommitLagMillis()).isEqualTo(3000);
                    assertThat(plugin.getOverlapMillis()).isEqualTo(900_000);
                    assertThat(plugin.getAuditHorizonMillis()).isEqualTo(21_600_000);
                    assertThat(plugin.getBacklogAlarmMillis()).isEqualTo(7_200_000);
                    assertThat(plugin.getBatchSize()).isEqualTo(100);
                    assertThat(plugin.getMaxBackoffMillis()).isEqualTo(60_000);
                    assertThat(plugin.getEntityTypesCsv()).isEqualTo("Authorization,User");
                    assertThat(plugin.getCategoriesCsv()).isEqualTo("Admin");
                    assertThat(plugin.getIncludeValues()).isFalse();
                    assertThat(plugin.getHttpUrl()).isEqualTo("https://siem.example.org/ingest");
                    assertThat(plugin.getHttpAuthorization()).isEqualTo("Bearer t");
                    assertThat(plugin.getHttpHeaders()).containsEntry("X-Tenant", "acme");
                    assertThat(plugin.getHttpTimeoutMillis()).isEqualTo(3000);
                    assertThat(plugin.getSyslogHost()).isEqualTo("syslog.example.org");
                    assertThat(plugin.getSyslogPort()).isEqualTo(6514);
                    assertThat(plugin.getSyslogFacility()).isEqualTo(10);
                    assertThat(plugin.getSyslogSeverity()).isEqualTo(4);
                    assertThat(plugin.getSyslogAppName()).isEqualTo("ops");
                    assertThat(plugin.getSyslogHostname()).isEqualTo("node-9");
                    assertThat(plugin.getSyslogTcpFraming()).isEqualTo("newline");
                    assertThat(plugin.getSyslogTimeoutMillis()).isEqualTo(4000);
                    assertThat(plugin.getSyslogMaxMessageBytes()).isEqualTo(4096);
                });
    }

    @Test
    void theDefaultsMatchThePlugin() {
        runner.run(context -> {
            AuditExportPlugin bound = context.getBean(AuditExportPlugin.class);
            AuditExportPlugin defaults = new AuditExportPlugin();
            assertThat(bound)
                    .usingRecursiveComparison()
                    .comparingOnlyFields(
                            "sinkType",
                            "format",
                            "syslogPort",
                            "syslogFacility",
                            "syslogSeverity",
                            "syslogAppName",
                            "syslogTcpFraming",
                            "syslogTimeoutMillis",
                            "syslogMaxMessageBytes",
                            "httpTimeoutMillis",
                            "cursorName",
                            "initialPosition",
                            "pollIntervalMillis",
                            "commitLagMillis",
                            "overlapMillis",
                            "auditHorizonMillis",
                            "backlogAlarmMillis",
                            "batchSize",
                            "maxBackoffMillis",
                            "includeValues",
                            "exporterUserId")
                    .isEqualTo(defaults);
        });
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AuditExportPlugin.class));
    }

    @Test
    void backsOffForAUserDefinedPlugin() {
        AuditExportPlugin own = new AuditExportPlugin();
        runner.withBean(AuditExportPlugin.class, () -> own)
                .run(context ->
                        assertThat(context.getBean(AuditExportPlugin.class)).isSameAs(own));
    }
}
