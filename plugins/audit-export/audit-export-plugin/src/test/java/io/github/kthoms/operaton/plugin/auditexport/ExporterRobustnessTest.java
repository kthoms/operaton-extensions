/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.UserOperationLogEntry;
import org.operaton.bpm.engine.impl.identity.Authentication;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/** Paging edge cases, the poller's error boundary, the caller's authentication, concurrent exporters, the backlog. */
class ExporterRobustnessTest {

    private final TestEngines engines = new TestEngines();

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engines.close();
    }

    private static List<String> allRowIds(ProcessEngine engine) {
        return engine.getHistoryService().createUserOperationLogQuery().list().stream()
                .map(UserOperationLogEntry::getId)
                .toList();
    }

    /** A property change by the exporter's user id, then several rows, all in one millisecond. */
    private static void sameMillisecondGroup(ProcessEngine engine, long millis, String user) {
        ClockUtil.setCurrentTime(new Date(millis));
        engine.getIdentityService().setAuthentication("audit-export", List.of("operaton-admin"));
        try {
            engine.getManagementService().setProperty("setting-" + user, "v");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        TestEngines.runApproval(engine, user);
    }

    @ParameterizedTest(name = "batch size {0}")
    @ValueSource(ints = {1, 2})
    void groupsOfOneMillisecondLargerThanTheBatchAreExportedWholeAndTheCursorMovesOnEveryCycle(int batchSize) {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        plugin.setBatchSize(batchSize);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        long t = System.currentTimeMillis() - 60_000;
        ClockUtil.setCurrentTime(new Date(t - 1_000));
        TestEngines.deployTaskProcess(engine);
        List<String> cursors = new ArrayList<>();

        for (String user : List.of("alice", "bob", "carol")) {
            sameMillisecondGroup(engine, t, user);
            ClockUtil.setCurrentTime(new Date(t + 1_000));
            int sent = plugin.exportNow();
            assertThat(sent).as("cycle for %s", user).isGreaterThan(batchSize);
            assertThat(sink.ids()).as("after %s", user).containsExactlyInAnyOrderElementsOf(allRowIds(engine));
            cursors.add(engine.getManagementService().getProperties().get("audit-export.cursor.default"));
            t += 2_000;
        }

        assertThat(cursors).doesNotHaveDuplicates();
        assertThat(sink.ids()).doesNotHaveDuplicates();
        assertThat(sink.events())
                .filteredOn(e -> "audit-export".equals(e.userId()))
                .hasSize(3);
        assertThat(sink.batches).allSatisfy(b -> assertThat(b).hasSizeLessThanOrEqualTo(batchSize));
    }

    @Test
    void exportNowRestoresTheCallersAuthentication() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");

        engine.getIdentityService().setAuthentication("carol", List.of("clerks"), List.of("tenant-1"));
        try {
            assertThat(plugin.exportNow()).isPositive();

            Authentication after = engine.getIdentityService().getCurrentAuthentication();
            assertThat(after.getUserId()).isEqualTo("carol");
            assertThat(after.getGroupIds()).containsExactly("clerks");
            assertThat(after.getTenantIds()).containsExactly("tenant-1");
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
    }

    /** Throws an {@link Error} on the first send, like a {@code NoSuchMethodError} after an engine upgrade. */
    private static final class ErrorOnceSink implements AuditSink {
        final AtomicInteger calls = new AtomicInteger();
        final List<AuditEvent> events = new CopyOnWriteArrayList<>();

        @Override
        public String describe() {
            return "error-once";
        }

        @Override
        public void send(List<AuditEvent> batch) {
            if (calls.getAndIncrement() == 0) {
                throw new NoSuchMethodError("org.example.Gone.method()");
            }
            events.addAll(batch);
        }

        @Override
        public void close() {}
    }

    @Test
    void anErrorInACycleIsLoggedCountedAndTheExportRecovers() {
        ErrorOnceSink sink = new ErrorOnceSink();
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setSink(sink);
        plugin.setInitialPosition("oldest");
        plugin.setCommitLagMillis(0);
        plugin.setPollIntervalMillis(50);
        plugin.setMaxBackoffMillis(200);
        try (LogCapture log = new LogCapture(ExportScheduler.class)) {
            ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
            TestEngines.deployTaskProcess(engine);
            TestEngines.runApproval(engine, "alice");

            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(sink.events)
                            .extracting(AuditEvent::id)
                            .containsExactlyInAnyOrderElementsOf(allRowIds(engine)));

            assertThat(plugin.getStatistics().getFailedCycles()).isGreaterThanOrEqualTo(1);
            assertThat(plugin.getStatistics().getLastError())
                    .contains("java.lang.NoSuchMethodError")
                    .contains("org.example.Gone.method()");
            assertThat(log.at(Level.ERROR)).anySatisfy(m -> assertThat(m).contains("NoSuchMethodError"));
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(plugin.getStatistics().getConsecutiveFailures())
                            .isZero());
        }
    }

    /** Blocks the first send until released, so a second exporter can move the shared cursor meanwhile. */
    private static final class GateSink implements AuditSink {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String describe() {
            return "gate";
        }

        @Override
        public void send(List<AuditEvent> batch) {
            if (calls.getAndIncrement() == 0) {
                entered.countDown();
                try {
                    if (!release.await(30, TimeUnit.SECONDS)) {
                        throw new AuditExportException("the test never released the gate");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AuditExportException("interrupted", e);
                }
            }
        }

        @Override
        public void close() {}
    }

    @Test
    void twoExportersOnOneCursorNameAreDetectedInsteadOfSilentlyOverwritingEachOther() throws Exception {
        String database = TestEngines.newDatabase();
        GateSink gate = new GateSink();
        AuditExportPlugin first = ExportCursorTest.plugin(new RecordingSink());
        first.setSink(gate);
        ProcessEngine engineA = engines.build(database, first);
        TestEngines.deployTaskProcess(engineA);
        TestEngines.runApproval(engineA, "alice");
        RecordingSink otherSink = new RecordingSink();
        AuditExportPlugin second = ExportCursorTest.plugin(otherSink);
        engines.build(database, second, cfg -> cfg.setProcessEngineName(database + "-b"));

        CompletableFuture<Integer> blocked = CompletableFuture.supplyAsync(first::exportNow);
        assertThat(gate.entered.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(second.exportNow()).isPositive();
        gate.release.countDown();

        assertThatThrownBy(() -> blocked.get(30, TimeUnit.SECONDS))
                .hasCauseInstanceOf(AuditExportException.class)
                .hasMessageContaining("changed by someone else");
    }

    @Test
    void aFailingExportRaisesTheBacklogAlarmWhenTheOldestWaitingRowIsOlderThanTheAlarm() {
        RecordingSink sink = new RecordingSink();
        sink.failNext(Integer.MAX_VALUE);
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        plugin.setPollIntervalMillis(50);
        plugin.setMaxBackoffMillis(100);
        plugin.setBacklogAlarmMillis(Duration.ofHours(1).toMillis());
        try (LogCapture log = new LogCapture(ExportScheduler.class)) {
            ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
            ClockUtil.setCurrentTime(
                    new Date(System.currentTimeMillis() - Duration.ofHours(2).toMillis()));
            TestEngines.deployTaskProcess(engine);
            TestEngines.runApproval(engine, "alice");
            ClockUtil.reset();

            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() ->
                            assertThat(plugin.getStatistics().isBacklogAlarm()).isTrue());

            assertThat(plugin.getStatistics().getBacklogAgeMillis())
                    .isGreaterThanOrEqualTo(Duration.ofHours(2).toMillis() - 60_000);
            assertThat(log.at(Level.ERROR))
                    .anySatisfy(m -> assertThat(m).contains("backlog alarm").contains("historyTimeToLive"));
        }
    }

    @Test
    void aFailingExportWithAYoungBacklogMeasuresItWithoutAnAlarm() {
        RecordingSink sink = new RecordingSink();
        sink.failNext(Integer.MAX_VALUE);
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        plugin.setPollIntervalMillis(50);
        plugin.setMaxBackoffMillis(100);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() ->
                        assertThat(plugin.getStatistics().getBacklogAgeMillis()).isPositive());

        assertThat(plugin.getStatistics().isBacklogAlarm()).isFalse();
    }
}
