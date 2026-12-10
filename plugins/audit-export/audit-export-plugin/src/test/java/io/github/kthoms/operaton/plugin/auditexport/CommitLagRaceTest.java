/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.UserOperationLogEntry;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/**
 * Rows that appear behind the watermark: a transaction that stays open (two real transactions on a real engine; the
 * row's timestamp is taken when it is written, its visibility starts at commit) and a node whose clock is behind (a row
 * written with an earlier clock after the export has moved on).
 */
class CommitLagRaceTest {

    private static final long LAG_MILLIS = 2_000;
    private static final long OVERLAP_MILLIS = 60_000;

    private final TestEngines engines = new TestEngines();
    private final ExecutorService writer = Executors.newSingleThreadExecutor();

    @AfterEach
    void tearDown() {
        writer.shutdownNow();
        ClockUtil.reset();
        engines.close();
    }

    /** Opens a command as "mallory" that writes one operation log row, announces it, waits for the release, commits. */
    private Future<?> openTransaction(
            ProcessEngine engine, CountDownLatch written, CountDownLatch release, String propertyName) {
        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        return writer.submit(() -> {
            engine.getIdentityService().setAuthenticatedUserId("mallory");
            try {
                cfg.getCommandExecutorTxRequired().execute(commandContext -> {
                    engine.getManagementService().setProperty(propertyName, "v");
                    written.countDown();
                    try {
                        if (!release.await(60, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("the test never released the open transaction");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted while the transaction was open", e);
                    }
                    return null;
                });
            } finally {
                engine.getIdentityService().clearAuthentication();
            }
        });
    }

    private static List<String> rowsOf(ProcessEngine engine, String user) {
        return engine.getHistoryService().createUserOperationLogQuery().userId(user).list().stream()
                .map(UserOperationLogEntry::getId)
                .toList();
    }

    /** Writes one operation log row as {@code user} with the engine clock at {@code millis}, like a skewed node. */
    private static List<String> writeAt(ProcessEngine engine, String user, long millis, String property) {
        ClockUtil.setCurrentTime(new Date(millis));
        engine.getIdentityService().setAuthenticatedUserId(user);
        try {
            engine.getManagementService().setProperty(property, "v");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        return rowsOf(engine, user);
    }

    private static AuditExportPlugin plugin(RecordingSink sink) {
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        plugin.setCommitLagMillis(LAG_MILLIS);
        plugin.setOverlapMillis(OVERLAP_MILLIS);
        return plugin;
    }

    @Test
    void exportNowInsideACallersTransactionReadsOnlyCommittedRowsAndItsCursorWriteDoesNotRollBack() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        long t0 = System.currentTimeMillis();
        List<String> committed = writeAt(engine, "alice", t0 + 1_000, "committed");
        int[] exportedInside = {-1};

        // the caller's transaction: a row is written and flushed (in the database, not committed; like an earlier
        // engine call inside one Spring transaction), exportNow runs, then the caller rolls back
        ClockUtil.setCurrentTime(new Date(t0 + 2_000));
        engine.getIdentityService().setAuthenticatedUserId("mallory");
        try {
            assertThatThrownBy(() -> cfg.getCommandExecutorTxRequired().execute(commandContext -> {
                        engine.getManagementService().setProperty("rolled-back", "v");
                        commandContext.getDbEntityManager().flush();
                        ClockUtil.setCurrentTime(new Date(t0 + 10_000));
                        exportedInside[0] = plugin.exportNow();
                        throw new IllegalStateException("the caller rolls back");
                    }))
                    .hasMessageContaining("the caller rolls back");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }

        assertThat(rowsOf(engine, "mallory")).as("rolled back").isEmpty();
        assertThat(exportedInside[0]).isEqualTo(1);
        assertThat(sink.ids()).as("the uncommitted row was not exported").containsExactlyElementsOf(committed);
        ClockUtil.setCurrentTime(new Date(t0 + 11_000));
        assertThat(plugin.exportNow())
                .as("the cursor write committed on its own")
                .isZero();
        assertThat(sink.ids()).containsExactlyElementsOf(committed);
    }

    @Test
    void aRowCommittedByATransactionThatStayedOpenLongerThanTheCommitLagIsExportedOnce() throws Exception {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);

        long t0 = System.currentTimeMillis();
        ClockUtil.setCurrentTime(new Date(t0));
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> open = openTransaction(engine, written, release, "race-probe");
        assertThat(written.await(30, TimeUnit.SECONDS)).isTrue();

        // the transaction stays open for 10 s of engine time (5 times the lag); other work commits and is exported
        ClockUtil.setCurrentTime(new Date(t0 + 10_000));
        TestEngines.runApproval(engine, "alice");
        ClockUtil.setCurrentTime(new Date(t0 + 20_000));
        assertThat(plugin.exportNow()).isPositive();
        assertThat(rowsOf(engine, "mallory"))
                .as("not committed yet, so not visible")
                .isEmpty();

        release.countDown();
        open.get(30, TimeUnit.SECONDS);
        List<String> committed = rowsOf(engine, "mallory");
        assertThat(committed).hasSize(1);

        ClockUtil.setCurrentTime(new Date(t0 + 40_000));
        assertThat(plugin.exportNow()).isEqualTo(1);
        plugin.exportNow();

        assertThat(sink.ids()).containsAll(committed).doesNotHaveDuplicates();
        assertThat(plugin.getStatistics().getLateRows()).isEqualTo(1);
        assertThat(plugin.getStatistics().getGapRows()).isZero();
    }

    @Test
    void aTransactionThatCommitsWithinTheCommitLagIsExportedAndNotRepeated() throws Exception {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);

        long t0 = System.currentTimeMillis();
        ClockUtil.setCurrentTime(new Date(t0));
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> open = openTransaction(engine, written, release, "race-probe-short");
        assertThat(written.await(30, TimeUnit.SECONDS)).isTrue();

        // 1 s later (inside the lag) the poller runs: the open row is not visible and the watermark must not pass it
        ClockUtil.setCurrentTime(new Date(t0 + 1_000));
        plugin.exportNow();
        release.countDown();
        open.get(30, TimeUnit.SECONDS);
        List<String> committed = rowsOf(engine, "mallory");
        assertThat(committed).hasSize(1);

        ClockUtil.setCurrentTime(new Date(t0 + 10_000));
        plugin.exportNow();
        plugin.exportNow();

        assertThat(sink.ids()).containsAll(committed).doesNotHaveDuplicates();
        assertThat(plugin.getStatistics().getLateRows()).isZero();
    }

    @Test
    void aRowFromASkewedClockWithinTheOverlapIsExportedAndOneBeyondItIsExportedWithAGapEventAndAnError() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        long t0 = System.currentTimeMillis();
        ClockUtil.setCurrentTime(new Date(t0));
        TestEngines.runApproval(engine, "alice");
        ClockUtil.setCurrentTime(new Date(t0 + 5_000));
        plugin.exportNow();
        int before = sink.ids().size();

        // 30 s behind the watermark (more than the lag, less than the overlap): exported as a late row
        List<String> skewed = writeAt(engine, "skewed", t0 - 30_000, "skew-1");
        ClockUtil.setCurrentTime(new Date(t0 + 6_000));
        assertThat(plugin.exportNow()).isEqualTo(1);
        assertThat(sink.ids()).containsAll(skewed).hasSize(before + 1);
        assertThat(plugin.getStatistics().getLateRows()).isEqualTo(1);
        assertThat(plugin.getStatistics().getGapRows()).isZero();

        // 90 s behind (more than the overlap, less than twice): exported, plus a gap event, an ERROR and a statistic
        List<String> beyond = writeAt(engine, "beyond", t0 - 90_000, "skew-2");
        ClockUtil.setCurrentTime(new Date(t0 + 7_000));
        try (LogCapture log = new LogCapture(AuditExporter.class)) {
            assertThat(plugin.exportNow()).isEqualTo(2);
            assertThat(log.at(Level.ERROR))
                    .singleElement()
                    .satisfies(m ->
                            assertThat(m).contains("more than overlap=60000 ms").contains(beyond.get(0)));
        }
        assertThat(sink.ids()).containsAll(beyond);
        assertThat(sink.events())
                .filteredOn(e -> "AuditExport".equals(e.entityType()))
                .singleElement()
                .satisfies(gap -> {
                    assertThat(gap.operationType()).isEqualTo("LateRowsBeyondOverlap");
                    assertThat(gap.newValue()).isEqualTo(beyond.get(0));
                    assertThat(gap.id()).startsWith("gap-default-");
                });
        assertThat(plugin.getStatistics().getGapRows()).isEqualTo(1);
        assertThat(plugin.getStatistics().getLastGap()).contains("more than overlap");
        assertThat(sink.ids()).doesNotHaveDuplicates();
        assertThat(plugin.exportNow()).isZero();
    }

    @Test
    void aRowMoreThanTwiceTheOverlapBehindIsNotExportedButReportedWithItsTimeRangeAndCount() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        long t0 = System.currentTimeMillis();
        ClockUtil.setCurrentTime(new Date(t0));
        TestEngines.runApproval(engine, "alice");
        ClockUtil.setCurrentTime(new Date(t0 + 5_000));
        plugin.exportNow();
        assertThat(plugin.getStatistics().getGapRows()).isZero();

        // behind the re-check window of 2 x overlap, inside the audit horizon: not exported, reported loudly
        List<String> tooLate = writeAt(engine, "toolate", t0 - 3 * OVERLAP_MILLIS, "skew-3");
        ClockUtil.setCurrentTime(new Date(t0 + 6_000));
        try (LogCapture log = new LogCapture(AuditExporter.class)) {
            assertThat(plugin.exportNow()).isEqualTo(1);
            assertThat(log.at(Level.ERROR))
                    .singleElement()
                    .satisfies(m ->
                            assertThat(m).contains("1 operation log row(s)").contains("NOT exported"));
        }
        assertThat(sink.ids()).doesNotContainAnyElementsOf(tooLate);
        AuditEvent gap = sink.events().stream()
                .filter(e -> "AuditExport".equals(e.entityType()))
                .reduce((a, b) -> {
                    throw new AssertionError("more than one gap event: " + a + ", " + b);
                })
                .orElseThrow(() -> new AssertionError("no gap event"));
        assertThat(gap.operationType()).isEqualTo("LateRowsNotExported");
        assertThat(gap.newValue()).isEqualTo("1");
        assertThat(gap.id()).startsWith("gap-default-h");
        // the reported time range holds the missed row's timestamp
        long rowTime = engine.getHistoryService()
                .createUserOperationLogQuery()
                .userId("toolate")
                .singleResult()
                .getTimestamp()
                .getTime();
        String annotation = gap.annotation();
        Matcher range = Pattern.compile("in \\[([^,]+), ([^)]+)\\)").matcher(annotation);
        assertThat(range.find()).as(annotation).isTrue();
        assertThat(Instant.parse(range.group(1)).toEpochMilli()).isLessThanOrEqualTo(rowTime);
        assertThat(Instant.parse(range.group(2)).toEpochMilli()).isGreaterThan(rowTime);
        assertThat(plugin.getStatistics().getGapRows()).isEqualTo(1);
        assertThat(plugin.getStatistics().getMissedRows()).isEqualTo(1);
        assertThat(plugin.getStatistics().getLastGap()).contains("NOT exported");

        // reported once: the next cycle finds nothing new
        ClockUtil.setCurrentTime(new Date(t0 + 7_000));
        assertThat(plugin.exportNow()).isZero();
        assertThat(plugin.getStatistics().getMissedRows()).isEqualTo(1);
    }

    @Test
    void afterARestartALateRowIsFoundAndItsSliceIsSentAgainWithTheSameIds() {
        String database = TestEngines.newDatabase();
        RecordingSink first = new RecordingSink();
        AuditExportPlugin plugin1 = plugin(first);
        ProcessEngine engine1 = engines.build(database, plugin1);
        TestEngines.deployTaskProcess(engine1);
        long t0 = System.currentTimeMillis();
        ClockUtil.setCurrentTime(new Date(t0));
        TestEngines.runApproval(engine1, "alice");
        ClockUtil.setCurrentTime(new Date(t0 + 5_000));
        plugin1.exportNow();
        engine1.close();

        RecordingSink second = new RecordingSink();
        AuditExportPlugin plugin2 = plugin(second);
        ProcessEngine engine2 = engines.build(database, plugin2);
        List<String> late = writeAt(engine2, "skewed", t0 - 20_000, "after-restart");
        ClockUtil.setCurrentTime(new Date(t0 + 6_000));
        plugin2.exportNow();

        assertThat(second.ids()).containsAll(late).doesNotHaveDuplicates();
        // a resent row carries the id it had the first time, so the receiver's dedupe absorbs the repeat
        assertThat(second.ids())
                .allSatisfy(id -> assertThat(first.ids().contains(id) || late.contains(id))
                        .isTrue());
        assertThat(plugin2.getStatistics().getGapRows()).isZero();
        assertThat(plugin2.exportNow()).isZero();
    }
}
