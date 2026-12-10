/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    /** Settings that are objects and can only be set from code; the README says so. */
    private static final Set<String> CODE_ONLY = Set.of("setSink", "setHttpHeaders");

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("sinkType", "syslog-tcp");
        properties.put("format", "cef");
        properties.put("httpUrl", "https://siem.example.org/ingest");
        properties.put("httpAuthorization", "Bearer t");
        properties.put("httpHeadersLines", "X-A=1\n# comment\nX-B = 2");
        properties.put("httpTimeoutMillis", "1500");
        properties.put("syslogHost", "syslog.example.org");
        properties.put("syslogPort", "6514");
        properties.put("syslogFacility", "10");
        properties.put("syslogSeverity", "4");
        properties.put("syslogAppName", "ops");
        properties.put("syslogHostname", "node-9");
        properties.put("syslogTcpFraming", "newline");
        properties.put("syslogTimeoutMillis", "2500");
        properties.put("syslogMaxMessageBytes", "4096");
        properties.put("cefDeviceVersion", "2.2");
        properties.put("cursorName", "siem-a");
        properties.put("initialPosition", "oldest");
        properties.put("pollIntervalMillis", "2000");
        properties.put("commitLagMillis", "3000");
        properties.put("overlapMillis", "120000");
        properties.put("auditHorizonMillis", "7200000");
        properties.put("batchSize", "100");
        properties.put("maxBackoffMillis", "60000");
        properties.put("entityTypesCsv", "Authorization, User");
        properties.put("categoriesCsv", "Admin");
        properties.put("includeValues", "false");
        properties.put("exporterUserId", "siem-exporter");
        AuditExportPlugin plugin = new AuditExportPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(plugin.getSinkType()).isEqualTo("syslog-tcp");
        assertThat(plugin.getFormat()).isEqualTo("cef");
        assertThat(plugin.getHttpHeaders()).containsOnly(Map.entry("X-A", "1"), Map.entry("X-B", "2"));
        assertThat(plugin.getHttpTimeoutMillis()).isEqualTo(1500);
        assertThat(plugin.getSyslogPort()).isEqualTo(6514);
        assertThat(plugin.getSyslogFacility()).isEqualTo(10);
        assertThat(plugin.getPollIntervalMillis()).isEqualTo(2000L);
        assertThat(plugin.getCommitLagMillis()).isEqualTo(3000L);
        assertThat(plugin.getOverlapMillis()).isEqualTo(120000L);
        assertThat(plugin.getAuditHorizonMillis()).isEqualTo(7200000L);
        assertThat(plugin.getMaxBackoffMillis()).isEqualTo(60000L);
        assertThat(plugin.getBatchSize()).isEqualTo(100);
        assertThat(plugin.getEntityTypesCsv()).isEqualTo("Authorization, User");
        assertThat(plugin.getIncludeValues()).isFalse();
        assertThat(plugin.getExporterUserId()).isEqualTo("siem-exporter");
    }

    @Test
    void everySetterIsApplicableByTheEngineOrListedAsCodeOnly() {
        for (Method method : AuditExportPlugin.class.getMethods()) {
            if (!method.getName().startsWith("set") || method.getParameterCount() != 1) {
                continue;
            }
            if (CODE_ONLY.contains(method.getName())) {
                continue;
            }
            assertThat(CONVERTIBLE)
                    .as("%s takes a type bpm-platform.xml cannot pass", method.getName())
                    .contains(method.getParameterTypes()[0]);
        }
    }
}
