/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.UserOperationLogEntry;
import org.operaton.bpm.engine.impl.plugin.AdministratorAuthorizationPlugin;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/** The delivery semantics against a real embedded engine: cursor, repeat after failure, restart, ties, lag. */
class ExportCursorTest {

    private final TestEngines engines = new TestEngines();

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engines.close();
    }

    static AuditExportPlugin plugin(RecordingSink sink) {
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setSink(sink);
        plugin.setInitialPosition("oldest");
        plugin.setCommitLagMillis(0);
        plugin.setPollIntervalMillis(3_600_000);
        plugin.setMaxBackoffMillis(3_600_000);
        return plugin;
    }

    private static List<String> allRowIds(ProcessEngine engine) {
        return engine.getHistoryService().createUserOperationLogQuery().list().stream()
                .filter(e -> !"audit-export".equals(e.getUserId()))
                .map(UserOperationLogEntry::getId)
                .toList();
    }

    @Test
    void exportsEveryRowOnceAndTheSecondCycleHasNothingToSend() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        TestEngines.grantRead(engine, "admin", "bob");

        int first = plugin.exportNow();
        int second = plugin.exportNow();

        List<String> expected = allRowIds(engine);
        assertThat(expected).isNotEmpty();
        assertThat(first).isEqualTo(expected.size());
        assertThat(second).isZero();
        assertThat(sink.ids()).containsExactlyInAnyOrderElementsOf(expected).doesNotHaveDuplicates();
        assertThat(sink.events())
                .anySatisfy(e -> {
                    assertThat(e.entityType()).isEqualTo("Task");
                    assertThat(e.operationType()).isEqualTo("Claim");
                    assertThat(e.userId()).isEqualTo("alice");
                    assertThat(e.engine()).isEqualTo(engine.getName());
                    assertThat(e.taskId()).isNotNull();
                })
                .anySatisfy(e -> {
                    assertThat(e.entityType()).isEqualTo("Authorization");
                    assertThat(e.operationType()).isEqualTo("Create");
                    assertThat(e.category()).isEqualTo("Admin");
                    assertThat(e.userId()).isEqualTo("admin");
                });
    }

    @Test
    void theExporterWritesNothingToTheOperationLogAndAPropertyChangeByItsUserIdIsExported() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");

        plugin.exportNow();
        long rowsAfterFirst =
                engine.getHistoryService().createUserOperationLogQuery().count();
        plugin.exportNow();

        // the cursor write goes around ManagementService.setProperty, so it logs no "Property" row
        assertThat(engine.getHistoryService().createUserOperationLogQuery().count())
                .isEqualTo(rowsAfterFirst);
        assertThat(engine.getHistoryService()
                        .createUserOperationLogQuery()
                        .userId("audit-export")
                        .count())
                .isZero();
        assertThat(sink.sendAttempts.get()).isEqualTo(1);
        assertThat(engine.getManagementService().getProperties()).containsKey("audit-export.cursor.default");

        // someone acting under the exporter's user id changes a property, or the cursor itself: both are exported
        engine.getIdentityService().setAuthentication("audit-export", List.of("operaton-admin"));
        try {
            engine.getManagementService().setProperty("some.setting", "x");
            engine.getManagementService().setProperty("audit-export.cursor.other", "x");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        plugin.exportNow();

        assertThat(sink.events())
                .filteredOn(e -> "audit-export".equals(e.userId()))
                .extracting(AuditEvent::newValue)
                .containsExactlyInAnyOrder("some.setting", "audit-export.cursor.other");
    }

    @Test
    void aFailedSendLeavesTheCursorAndTheSameBatchIsSentAgainThenNeverAgain() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        String cursorBefore = engine.getManagementService().getProperties().get("audit-export.cursor.default");

        sink.failNext(1);
        assertThatThrownBy(plugin::exportNow)
                .isInstanceOf(AuditExportException.class)
                .hasMessageContaining("told to fail");
        assertThat(engine.getManagementService().getProperties().get("audit-export.cursor.default"))
                .isEqualTo(cursorBefore);
        assertThat(sink.batches).isEmpty();

        int delivered = plugin.exportNow();
        int again = plugin.exportNow();

        assertThat(delivered).isEqualTo(allRowIds(engine).size());
        assertThat(sink.ids())
                .containsExactlyInAnyOrderElementsOf(allRowIds(engine))
                .doesNotHaveDuplicates();
        assertThat(again).isZero();
        assertThat(sink.sendAttempts.get()).isEqualTo(2);
    }

    @Test
    void theCursorSurvivesAnEngineRestartAndOnlyNewRowsAreSent() {
        String database = TestEngines.newDatabase();
        RecordingSink first = new RecordingSink();
        AuditExportPlugin plugin1 = plugin(first);
        ProcessEngine engine1 = engines.build(database, plugin1);
        TestEngines.deployTaskProcess(engine1);
        TestEngines.runApproval(engine1, "alice");
        plugin1.exportNow();
        Set<String> sentBefore = new HashSet<>(first.ids());
        engine1.close();

        RecordingSink second = new RecordingSink();
        AuditExportPlugin plugin2 = plugin(second);
        ProcessEngine engine2 = engines.build(database, plugin2);
        TestEngines.runApproval(engine2, "carol");
        plugin2.exportNow();

        assertThat(second.ids()).isNotEmpty().doesNotContainAnyElementsOf(sentBefore);
        assertThat(second.events()).allSatisfy(e -> assertThat(e.userId()).isIn("carol"));
        Set<String> all = new HashSet<>(sentBefore);
        all.addAll(second.ids());
        assertThat(all).containsExactlyInAnyOrderElementsOf(allRowIds(engine2));
    }

    @Test
    void aNewCursorStartingAtNowIgnoresEarlierRows() {
        String database = TestEngines.newDatabase();
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin old = plugin(sink);
        ProcessEngine engine = engines.build(database, old);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        engine.close();
        ClockUtil.setCurrentTime(new Date(System.currentTimeMillis() + 60_000));

        RecordingSink now = new RecordingSink();
        AuditExportPlugin fresh = plugin(now);
        fresh.setInitialPosition("now");
        fresh.setCursorName("other");
        ProcessEngine again = engines.build(database, fresh);
        ClockUtil.setCurrentTime(new Date(System.currentTimeMillis() + 60_000));
        TestEngines.runApproval(again, "dave");
        fresh.exportNow();

        assertThat(now.events())
                .isNotEmpty()
                .allSatisfy(e -> assertThat(e.userId()).isEqualTo("dave"));
    }

    @Test
    void rowsWithTheSameTimestampAcrossBatchBoundariesAreNeitherLostNorRepeated() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        plugin.setBatchSize(3);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        Date fixed = new Date(System.currentTimeMillis() - 3_600_000);
        ClockUtil.setCurrentTime(fixed);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        TestEngines.runApproval(engine, "bob");
        List<String> rows = allRowIds(engine);
        assertThat(engine.getHistoryService().createUserOperationLogQuery().list().stream()
                        .filter(e -> !"audit-export".equals(e.getUserId()))
                        .toList())
                .allSatisfy(e -> assertThat(e.getTimestamp()).isEqualTo(fixed));
        assertThat(rows.size()).isGreaterThan(6);
        ClockUtil.reset();

        int sent = plugin.exportNow();

        assertThat(sent).isEqualTo(rows.size());
        assertThat(sink.ids()).containsExactlyInAnyOrderElementsOf(rows).doesNotHaveDuplicates();
        assertThat(sink.batches).allSatisfy(batch -> assertThat(batch.size()).isGreaterThanOrEqualTo(1));
    }

    @Test
    void rowsYoungerThanTheCommitLagWaitUntilTheyAreOldEnough() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        plugin.setCommitLagMillis(60_000);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");

        assertThat(plugin.exportNow()).isZero();

        ClockUtil.setCurrentTime(new Date(System.currentTimeMillis() + 120_000));
        assertThat(plugin.exportNow()).isEqualTo(allRowIds(engine).size());
    }

    @Test
    void anEntityTypeFilterExportsOnlyAuthorizationChanges() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        plugin.setEntityTypesCsv("Authorization");
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        TestEngines.grantRead(engine, "admin", "bob");

        plugin.exportNow();

        assertThat(sink.events())
                .isNotEmpty()
                .allSatisfy(e -> assertThat(e.entityType()).isEqualTo("Authorization"));
        assertThat(sink.events()).extracting(AuditEvent::property).contains("permissions", "resource");
    }

    @Test
    void valuesCanBeLeftOut() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        plugin.setIncludeValues(false);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        assertThat(engine.getHistoryService().createUserOperationLogQuery().list())
                .anySatisfy(e -> assertThat(e.getNewValue()).isNotNull());

        plugin.exportNow();

        assertThat(sink.events()).isNotEmpty().allSatisfy(e -> {
            assertThat(e.orgValue()).isNull();
            assertThat(e.newValue()).isNull();
        });
    }

    @Test
    void theExporterReadsHistoryWhenAuthorizationIsEnabled() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        AdministratorAuthorizationPlugin admin = new AdministratorAuthorizationPlugin();
        admin.setAdministratorGroupName("operaton-admin");
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin, cfg -> {
            cfg.setAuthorizationEnabled(true);
            cfg.setProcessEnginePlugins(List.of(admin, plugin));
        });
        engine.getIdentityService().setAuthentication("root", List.of("operaton-admin"));
        try {
            TestEngines.deployTaskProcess(engine);
            engine.getRuntimeService().startProcessInstanceByKey("approval");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        engine.getIdentityService().setAuthentication("root", List.of("operaton-admin"));
        long rows;
        try {
            rows = engine.getHistoryService().createUserOperationLogQuery().list().stream()
                    .filter(e -> !"audit-export".equals(e.getUserId()))
                    .count();
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        assertThat(rows).isPositive();

        assertThat(plugin.exportNow()).isEqualTo((int) rows);
        assertThat(engine.getIdentityService().getCurrentAuthentication()).isNull();
    }

    @Test
    void thePollerSendsOnItsOwnThreadOutsideAnyEngineCommandAndRecoversFromAFailure() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        plugin.setPollIntervalMillis(50);
        plugin.setMaxBackoffMillis(200);
        sink.failNext(2);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(sink.ids()).containsExactlyInAnyOrderElementsOf(allRowIds(engine)));

        assertThat(sink.threads).isNotEmpty().allSatisfy(t -> assertThat(t).startsWith("audit-export-"));
        assertThat(sink.insideCommand).isNotEmpty().containsOnly(false);
        assertThat(plugin.getStatistics().getFailedCycles()).isGreaterThanOrEqualTo(2);
        assertThat(plugin.getStatistics().getLastError()).contains("told to fail");
        assertThat(plugin.getStatistics().getConsecutiveFailures()).isZero();
        assertThat(sink.ids()).doesNotHaveDuplicates();
    }

    @Test
    void closingTheEngineStopsThePollerAndClosesTheSink() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        plugin.setPollIntervalMillis(50);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        String threadName = "audit-export-" + engine.getName();
        assertThat(Thread.getAllStackTraces().keySet())
                .anyMatch(t -> t.getName().equals(threadName));

        engine.close();

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(Thread.getAllStackTraces().keySet())
                        .noneMatch(t -> t.getName().equals(threadName)));
        assertThat(sink.closed).isTrue();
    }
}
