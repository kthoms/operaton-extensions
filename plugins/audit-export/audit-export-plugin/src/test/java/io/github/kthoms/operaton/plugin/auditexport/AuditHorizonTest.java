/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.UserOperationLogEntry;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/**
 * The audit horizon before the re-check window: rows that commit after they left the window are reported (not exported),
 * rows the exporter handed over itself never raise an alarm, removals are not alarms. Real engine, engine clock moved by
 * {@link ClockUtil}.
 */
class AuditHorizonTest {

    private static final long OVERLAP_MILLIS = 60_000;
    private static final long HORIZON_MILLIS = 3_600_000;
    /** {@code AuditExporter.Options.horizonSliceMillis()} for these settings: an eighth of an hour, in 6 s slices. */
    private static final long HORIZON_SLICE_MILLIS = 450_000;

    private final TestEngines engines = new TestEngines();

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engines.close();
    }

    private static AuditExportPlugin plugin(RecordingSink sink) {
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        plugin.setCommitLagMillis(2_000);
        plugin.setOverlapMillis(OVERLAP_MILLIS);
        plugin.setAuditHorizonMillis(HORIZON_MILLIS);
        return plugin;
    }

    /** Writes one operation log row as {@code user} with the engine clock at {@code millis}; returns its id. */
    private static String writeAt(ProcessEngine engine, String user, long millis) {
        ClockUtil.setCurrentTime(new Date(millis));
        engine.getIdentityService().setAuthenticatedUserId(user);
        try {
            engine.getManagementService().setProperty("p-" + user, "v");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        return engine.getHistoryService()
                .createUserOperationLogQuery()
                .userId(user)
                .singleResult()
                .getId();
    }

    private static int exportAt(AuditExportPlugin plugin, long millis) {
        ClockUtil.setCurrentTime(new Date(millis));
        return plugin.exportNow();
    }

    private static List<String> exportedRowIds(RecordingSink sink) {
        return sink.events().stream()
                .filter(e -> !"AuditExport".equals(e.entityType()))
                .map(AuditEvent::id)
                .toList();
    }

    @Test
    void rowsThatLeaveTheWindowOrThatTheWatermarkJumpsOverNeverRaiseAnAlarm() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long t0 = System.currentTimeMillis();
        List<String> written = new ArrayList<>();

        // one row per cycle, spaced so the window start crosses re-check slices, horizon slices and the horizon's end
        long[] offsets = {0, 20_000, 70_000, 180_000, 600_000, 2_400_000, 7_200_000, 7_201_000, 18_000_000};
        for (int i = 0; i < offsets.length; i++) {
            written.add(writeAt(engine, "step" + i, t0 + offsets[i]));
            exportAt(plugin, t0 + offsets[i] + 5_000);
            assertThat(exportAt(plugin, t0 + offsets[i] + 6_000))
                    .as("cycle after step %d", i)
                    .isZero();
        }
        // several rows exported in one batch: the watermark jumps over re-check slices that were never tracked
        long t1 = t0 + 21_600_000;
        written.add(writeAt(engine, "jump-a", t1));
        written.add(writeAt(engine, "jump-b", t1 + 600_000));
        written.add(writeAt(engine, "jump-c", t1 + 1_500_000));
        written.add(writeAt(engine, "jump-d", t1 + 3_000_000));
        assertThat(exportAt(plugin, t1 + 3_010_000)).isEqualTo(4);
        for (long later = 1; later <= 3; later++) {
            assertThat(exportAt(plugin, t1 + 3_010_000 + later * 1_000)).isZero();
        }
        // and once more far ahead, so every one of them is in the horizon, then out of it
        written.add(writeAt(engine, "far", t1 + 2 * HORIZON_MILLIS));
        assertThat(exportAt(plugin, t1 + 2 * HORIZON_MILLIS + 5_000)).isEqualTo(1);
        assertThat(exportAt(plugin, t1 + 2 * HORIZON_MILLIS + 6_000)).isZero();

        assertThat(exportedRowIds(sink)).containsAll(written).doesNotHaveDuplicates();
        assertThat(plugin.getStatistics().getMissedRows()).isZero();
        assertThat(plugin.getStatistics().getGapRows()).isZero();
        assertThat(plugin.getStatistics().getLateRows()).isZero();
        assertThat(plugin.getStatistics().getCursor()).hasSizeLessThanOrEqualTo(300);
    }

    @Test
    void aRowThatCommitsIntoTheHorizonIsReportedAfterARestartToo() {
        String database = TestEngines.newDatabase();
        RecordingSink first = new RecordingSink();
        AuditExportPlugin plugin1 = plugin(first);
        ProcessEngine engine1 = engines.build(database, plugin1);
        long t0 = System.currentTimeMillis();
        writeAt(engine1, "alice", t0);
        exportAt(plugin1, t0 + 5_000);
        engine1.close();

        RecordingSink second = new RecordingSink();
        AuditExportPlugin plugin2 = plugin(second);
        ProcessEngine engine2 = engines.build(database, plugin2);
        String late = writeAt(engine2, "late", t0 - 10 * 60_000);
        assertThat(exportAt(plugin2, t0 + 6_000)).isEqualTo(1);

        assertThat(second.ids()).doesNotContain(late);
        assertThat(second.events()).singleElement().satisfies(gap -> {
            assertThat(gap.entityType()).isEqualTo("AuditExport");
            assertThat(gap.operationType()).isEqualTo("LateRowsNotExported");
            assertThat(gap.newValue()).isEqualTo("1");
        });
        assertThat(plugin2.getStatistics().getMissedRows()).isEqualTo(1);
    }

    @Test
    void aRemovalIsNoAlarmAndARemovalInOneSliceDoesNotHideALateRowInAnother() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long t0 = System.currentTimeMillis();
        String old1 = writeAt(engine, "old1", t0 - 40 * 60_000);
        String old2 = writeAt(engine, "old2", t0 - 20 * 60_000);
        writeAt(engine, "now", t0);
        exportAt(plugin, t0 + 5_000);
        assertThat(exportAt(plugin, t0 + 6_000)).isZero();

        // a removal (as the history cleanup does) shrinks a horizon slice: no alarm
        engine.getHistoryService().deleteUserOperationLogEntry(old1);
        exportAt(plugin, t0 + 7_000);
        assertThat(plugin.getStatistics().getMissedRows()).isZero();

        // in one cycle: a removal in one horizon slice, a late row in another; the totals cancel, the slices do not
        engine.getHistoryService().deleteUserOperationLogEntry(old2);
        String late = writeAt(engine, "late", t0 - 35 * 60_000);
        exportAt(plugin, t0 + 8_000);
        assertThat(plugin.getStatistics().getMissedRows()).isEqualTo(1);
        assertThat(exportedRowIds(sink)).doesNotContain(late);
    }

    @Test
    void aRemovalInOneReCheckSliceDoesNotHideALateRowInAnotherSliceOfTheWindow() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long slice = OVERLAP_MILLIS / AuditExporter.SLICES_PER_OVERLAP;
        long base = (Math.floorDiv(System.currentTimeMillis(), slice) + 1) * slice;
        String inA = writeAt(engine, "in-a", base + 1_000);
        String inC = writeAt(engine, "in-c", base + 2 * slice + 1_000);
        assertThat(exportAt(plugin, base + 2 * slice + 5_000)).isEqualTo(2);
        assertThat(exportAt(plugin, base + 2 * slice + 6_000)).isZero();

        // in one cycle: an exported row of slice A is removed (any age), a late row commits into slice B; the window's
        // total is unchanged, the counts of the two slices are not
        engine.getHistoryService().deleteUserOperationLogEntry(inA);
        String late = writeAt(engine, "late-b", base + slice + 1_000);
        assertThat(exportAt(plugin, base + 2 * slice + 7_000)).isEqualTo(1);

        assertThat(exportedRowIds(sink)).containsExactly(inA, inC, late);
        assertThat(plugin.getStatistics().getLateRows()).isEqualTo(1);
        assertThat(plugin.getStatistics().getGapRows()).isZero();
        assertThat(plugin.getStatistics().getMissedRows()).isZero();
    }

    @Test
    void aLateRowAndARemovalInTheSameReCheckSliceAndCycleAreNotToldApartWhichIsTheDocumentedResidual() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long slice = OVERLAP_MILLIS / AuditExporter.SLICES_PER_OVERLAP;
        long base = (Math.floorDiv(System.currentTimeMillis(), slice) + 1) * slice;
        String inA = writeAt(engine, "in-a", base + 1_000);
        writeAt(engine, "in-c", base + 2 * slice + 1_000);
        exportAt(plugin, base + 2 * slice + 5_000);

        // README "What is not guaranteed": the count of slice A is unchanged, so the late row is not seen
        engine.getHistoryService().deleteUserOperationLogEntry(inA);
        String late = writeAt(engine, "late-a", base + 2_000);
        assertThat(exportAt(plugin, base + 2 * slice + 6_000)).isZero();

        assertThat(exportedRowIds(sink)).doesNotContain(late);
        assertThat(plugin.getStatistics().getLateRows()).isZero();
    }

    @Test
    void aLateRowAndARemovalOfAsManyRowsInTheSameHorizonSliceAndCycleAreNotToldApartWhichIsTheDocumentedResidual() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long t0 = System.currentTimeMillis();
        long sliceStart = Math.floorDiv(t0 - 40 * 60_000, HORIZON_SLICE_MILLIS) * HORIZON_SLICE_MILLIS;
        String old = writeAt(engine, "old", sliceStart + 1_000);
        writeAt(engine, "now", t0);
        exportAt(plugin, t0 + 5_000);

        // README "What is not guaranteed": the count of that slice is unchanged, so the late row is not seen
        engine.getHistoryService().deleteUserOperationLogEntry(old);
        String late = writeAt(engine, "late", sliceStart + 2_000);
        exportAt(plugin, t0 + 6_000);

        assertThat(plugin.getStatistics().getMissedRows()).isZero();
        assertThat(exportedRowIds(sink)).doesNotContain(late);
    }

    @Test
    void anOverlapChangeWarnsThatTheHorizonIsMeasuredAgain() {
        String database = TestEngines.newDatabase();
        AuditExportPlugin first = plugin(new RecordingSink());
        ProcessEngine engine1 = engines.build(database, first);
        long t0 = System.currentTimeMillis();
        writeAt(engine1, "alice", t0);
        exportAt(first, t0 + 5_000);
        engine1.close();

        AuditExportPlugin second = plugin(new RecordingSink());
        second.setOverlapMillis(2 * OVERLAP_MILLIS);
        try (LogCapture log = new LogCapture(AuditExporter.class)) {
            engines.build(database, second);
            exportAt(second, t0 + 6_000);
            assertThat(log.at(Level.WARN))
                    .anySatisfy(m -> assertThat(m)
                            .contains("the overlap changed")
                            .contains("the audit horizon is measured again"));
        }
    }

    @Test
    void aRowOlderThanTheHorizonIsNotDetectedWhichIsTheDocumentedBound() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long t0 = System.currentTimeMillis();
        writeAt(engine, "now", t0);
        exportAt(plugin, t0 + 5_000);

        // README "What is not guaranteed": more than 2 x overlap + audit horizon (+ one horizon slice) behind
        String tooOld = writeAt(engine, "too-old", t0 - 2 * OVERLAP_MILLIS - HORIZON_MILLIS - 2 * HORIZON_SLICE_MILLIS);
        exportAt(plugin, t0 + 6_000);

        assertThat(plugin.getStatistics().getMissedRows()).isZero();
        assertThat(exportedRowIds(sink)).doesNotContain(tooOld);
    }

    @Test
    void aRowJustInsideTheHorizonIsReported() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long t0 = System.currentTimeMillis();
        writeAt(engine, "now", t0);
        exportAt(plugin, t0 + 5_000);
        UserOperationLogEntry last = engine.getHistoryService()
                .createUserOperationLogQuery()
                .userId("now")
                .singleResult();
        long watermark = last.getTimestamp().getTime();

        // the guaranteed bound: a timestamp no more than 2 x overlap + audit horizon behind the watermark
        writeAt(engine, "edge", watermark - 2 * OVERLAP_MILLIS - HORIZON_MILLIS);
        exportAt(plugin, t0 + 6_000);

        assertThat(plugin.getStatistics().getMissedRows()).isEqualTo(1);
    }
}
