/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ProcessEngine;

/** An invalid configuration fails the engine start with a message naming the setting, and never the value. */
class PluginConfigurationTest {

    private final TestEngines engines = new TestEngines();

    @AfterEach
    void tearDown() {
        engines.close();
    }

    private static AuditExportPlugin http() {
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setHttpUrl("http://127.0.0.1:9/ingest");
        return plugin;
    }

    static Stream<Arguments> invalid() {
        return Stream.of(
                arg("no http url", p -> p.setHttpUrl(null), "needs httpUrl"),
                arg("relative url", p -> p.setHttpUrl("/ingest"), "absolute http(s) URL"),
                arg("ftp url", p -> p.setHttpUrl("ftp://host/x"), "absolute http(s) URL"),
                arg("unknown sink", p -> p.setSinkType("kafka"), "sinkType must be"),
                arg("unknown format", p -> p.setFormat("xml"), "format is unknown"),
                arg("syslog without host", p -> p.setSinkType("syslog-tcp"), "needs syslogHost"),
                arg(
                        "syslog port",
                        p -> {
                            p.setSinkType("syslog-udp");
                            p.setSyslogHost("h");
                            p.setSyslogPort(70000);
                        },
                        "syslogPort out of range"),
                arg(
                        "udp limit",
                        p -> {
                            p.setSinkType("syslog-udp");
                            p.setSyslogHost("h");
                            p.setSyslogMaxMessageBytes(10);
                        },
                        "syslogMaxMessageBytes"),
                arg(
                        "framing",
                        p -> {
                            p.setSinkType("syslog-tcp");
                            p.setSyslogHost("h");
                            p.setSyslogTcpFraming("lf");
                        },
                        "syslogTcpFraming"),
                arg(
                        "facility",
                        p -> {
                            p.setSinkType("syslog-tcp");
                            p.setSyslogHost("h");
                            p.setSyslogFacility(99);
                        },
                        "syslogFacility"),
                arg("cursor name", p -> p.setCursorName("has space"), "cursorName"),
                arg("long cursor name", p -> p.setCursorName("x".repeat(60)), "cursorName"),
                arg("position", p -> p.setInitialPosition("yesterday"), "initialPosition"),
                arg("interval", p -> p.setPollIntervalMillis(0), "pollIntervalMillis"),
                arg("lag", p -> p.setCommitLagMillis(-1), "commitLagMillis"),
                arg("overlap not above the lag", p -> p.setOverlapMillis(5_000), "overlapMillis"),
                arg("audit horizon", p -> p.setAuditHorizonMillis(0), "auditHorizonMillis"),
                arg("backlog alarm", p -> p.setBacklogAlarmMillis(-1), "backlogAlarmMillis"),
                arg("batch", p -> p.setBatchSize(0), "batchSize"),
                arg("backoff", p -> p.setMaxBackoffMillis(1), "maxBackoffMillis"),
                arg("user", p -> p.setExporterUserId(" "), "exporterUserId"),
                arg("empty entity type", p -> p.setEntityTypesCsv("Task,,User"), "element 2 is empty"),
                arg("bad header", p -> p.setHttpHeadersLines("no equals sign"), "not 'key=value'"),
                arg("restricted header", p -> p.setHttpHeadersLines("Host=evil"), "restricted"));
    }

    private static Arguments arg(String name, Consumer<AuditExportPlugin> change, String message) {
        return Arguments.of(name, change, message);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalid")
    void anInvalidSettingFailsTheEngineStart(String name, Consumer<AuditExportPlugin> change, String message) {
        AuditExportPlugin plugin = http();

        assertThatThrownBy(() -> {
                    change.accept(plugin);
                    engines.build(TestEngines.newDatabase(), plugin);
                })
                .hasStackTraceContaining(message);
    }

    static Stream<Arguments> invalidValues() {
        return Stream.of(
                Arguments.of((Consumer<AuditExportPlugin>) p -> p.setInitialPosition("SECRET-1"), "SECRET-1"),
                Arguments.of((Consumer<AuditExportPlugin>) p -> p.setSinkType("SECRET-2"), "SECRET-2"),
                Arguments.of((Consumer<AuditExportPlugin>) p -> p.setFormat("SECRET-3"), "SECRET-3"),
                Arguments.of((Consumer<AuditExportPlugin>) p -> p.setPollIntervalMillis(-987654), "987654"),
                Arguments.of((Consumer<AuditExportPlugin>) p -> p.setBatchSize(-987653), "987653"),
                Arguments.of(
                        (Consumer<AuditExportPlugin>) p -> {
                            p.setSinkType("syslog-tcp");
                            p.setSyslogHost("h");
                            p.setSyslogTcpFraming("SECRET-4");
                        },
                        "SECRET-4"),
                Arguments.of(
                        (Consumer<AuditExportPlugin>) p -> {
                            p.setSinkType("syslog-udp");
                            p.setSyslogHost("h");
                            p.setSyslogPort(987652);
                        },
                        "987652"));
    }

    /** README "Configuration": an invalid value is named by its setting, never echoed (it may be a secret). */
    @ParameterizedTest
    @MethodSource("invalidValues")
    void anInvalidValueIsNeverEchoedInTheMessage(Consumer<AuditExportPlugin> change, String value) {
        AuditExportPlugin plugin = http();
        change.accept(plugin);

        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), plugin))
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain(value);
                    }
                });
    }

    @Test
    void historyAutoOnAFreshDatabaseIsResolvedAndRefusedByItsResolvedLevel() {
        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), http(), cfg -> cfg.setHistory("auto")))
                .hasStackTraceContaining("resolved from history 'auto'")
                .hasStackTraceContaining("does not write the user operation log")
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("unset");
                    }
                });
    }

    @Test
    void historyAutoOnADatabaseAtLevelFullStartsAndExports() {
        String database = TestEngines.newDatabase();
        AuditExportPlugin first = http();
        engines.build(database, first).close();

        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        ProcessEngine engine = engines.build(database, plugin, cfg -> cfg.setHistory("auto"));
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");

        assertThat(plugin.exportNow()).isPositive();
    }

    @Test
    void theEngineDefaultThatLogsOnlyAuthenticatedOperationsIsReportedAtStart() {
        try (LogCapture log = new LogCapture(AuditExportPlugin.class)) {
            engines.build(TestEngines.newDatabase(), http());
            assertThat(log.at(Level.WARN))
                    .anySatisfy(m -> assertThat(m).contains("restrictUserOperationLogToAuthenticatedUsers is true"));
        }
        try (LogCapture log = new LogCapture(AuditExportPlugin.class)) {
            engines.build(
                    TestEngines.newDatabase(),
                    http(),
                    cfg -> cfg.setRestrictUserOperationLogToAuthenticatedUsers(false));
            assertThat(log.at(Level.WARN))
                    .noneSatisfy(m -> assertThat(m).contains("restrictUserOperationLogToAuthenticatedUsers"));
        }
    }

    @Test
    void aTimeZoneThatChangesItsOffsetLogsAWarnAndAFixedOffsetZoneDoesNot() {
        TimeZone saved = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"));
            try (LogCapture log = new LogCapture(AuditExportPlugin.class)) {
                engines.build(TestEngines.newDatabase(), http());
                assertThat(log.at(Level.WARN))
                        .anySatisfy(m -> assertThat(m)
                                .contains("the JVM time zone Europe/Berlin changes its UTC offset")
                                .contains("-Duser.timezone=UTC"));
            }
            // UTC, and a zone whose offset changed in the past only
            for (String zone : new String[] {"UTC", "Asia/Tokyo"}) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                try (LogCapture log = new LogCapture(AuditExportPlugin.class)) {
                    engines.build(TestEngines.newDatabase(), http());
                    assertThat(log.at(Level.WARN))
                            .as(zone)
                            .noneSatisfy(m -> assertThat(m).contains("changes its UTC offset"));
                }
            }
        } finally {
            TimeZone.setDefault(saved);
        }
    }

    @Test
    void aNoneHistoryLevelFailsTheEngineStart() {
        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), http(), cfg -> cfg.setHistory("none")))
                .hasStackTraceContaining("does not write the user operation log");
    }

    @Test
    void anActivityHistoryLevelFailsTheEngineStart() {
        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), http(), cfg -> cfg.setHistory("activity")))
                .hasStackTraceContaining("does not write the user operation log");
    }

    @Test
    void theAuditHistoryLevelDoesNotWriteTheOperationLogEither() {
        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), http(), cfg -> cfg.setHistory("audit")))
                .hasStackTraceContaining("does not write the user operation log");
    }

    @Test
    void aDisabledDatabaseHistoryHandlerFailsTheEngineStart() {
        assertThatThrownBy(() -> engines.build(
                        TestEngines.newDatabase(), http(), cfg -> cfg.setEnableDefaultDbHistoryEventHandler(false)))
                .hasStackTraceContaining("default database history event handler is disabled");
    }

    @Test
    void aPluginInstanceCannotServeTwoEngines() {
        AuditExportPlugin plugin = http();
        engines.build(TestEngines.newDatabase(), plugin);

        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), plugin))
                .hasStackTraceContaining("already serves an engine");
    }

    @Test
    void exportingBeforeAnEngineHasStartedThePluginIsAnError() {
        assertThatThrownBy(() -> http().exportNow()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theErrorMessagesNeverContainTheConfiguredSecrets() {
        AuditExportPlugin plugin = http();
        plugin.setHttpAuthorization("Bearer topsecret");
        plugin.setBatchSize(0);

        assertThatThrownBy(() -> engines.build(TestEngines.newDatabase(), plugin))
                .satisfies(e -> assertThat(String.valueOf(e.getMessage())).doesNotContain("topsecret"));
    }

    @Test
    void cefNeedsAnEngineVersionItCanDetermine() {
        AuditExportPlugin plugin = http();
        plugin.setFormat("cef");

        // the engine's jar manifest carries the version on the test class path, so no cefDeviceVersion is needed
        engines.build(TestEngines.newDatabase(), plugin);
    }
}
