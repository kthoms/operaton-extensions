/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.historyarchives3.internal.Sweeper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The sweep: which finished process instances a batch takes, the cursor that keeps a sweep from
 * taking them twice, and what the explicit requests select. Needs no S3: batches are only created.
 */
class SweepTest {

    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");

    private TestEngine testEngine;

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        if (testEngine != null) {
            testEngine.close();
        }
    }

    private TestEngine start(java.util.function.Consumer<HistoryArchiveS3Plugin> configure) {
        HistoryArchiveS3Plugin plugin = TestEngine.offlinePlugin();
        plugin.setSweepMinAge("PT0S");
        plugin.setInstancesPerJob(1);
        configure.accept(plugin);
        testEngine = TestEngine.start(plugin);
        return testEngine;
    }

    private String finishAt(Instant time) {
        ClockUtil.setCurrentTime(Date.from(time));
        return testEngine.finishedInstance(Variables.createVariables());
    }

    private void now(Instant time) {
        ClockUtil.setCurrentTime(Date.from(time));
    }

    @Test
    void aSweepTakesWhatFinishedAfterTheCursorAndMovesIt() {
        start(plugin -> {});
        HistoryArchive archive = testEngine.plugin.getArchive();
        String a = finishAt(T0);
        String b = finishAt(T0.plusSeconds(1));
        now(T0.plusSeconds(10));

        Batch first = archive.sweep().orElseThrow();

        assertThat(testEngine.idsOf(first)).containsExactlyInAnyOrder(a, b);
        assertThat(first.getTotalJobs()).as("one instance per job").isEqualTo(2);
        assertThat(archive.sweep()).as("nothing new since the cursor").isEmpty();

        String c = finishAt(T0.plusSeconds(20));
        now(T0.plusSeconds(30));
        Batch second = archive.sweep().orElseThrow();

        assertThat(testEngine.idsOf(second)).containsExactly(c);
        assertThat(archive.sweepCursor()).isPresent();
    }

    @Test
    void theCursorIsStoredBeforeTheFirstInstanceFinishesToo() {
        start(plugin -> {});
        HistoryArchive archive = testEngine.plugin.getArchive();
        assertThat(archive.sweepCursor()).isEmpty();
        now(T0);

        assertThat(archive.sweep()).isEmpty();

        assertThat(archive.sweepCursor()).hasValue(T0.plusMillis(1));
    }

    @Test
    void anInstanceThatFinishedWithinTheMinimumAgeWaits() {
        start(plugin -> plugin.setSweepMinAge("PT10M"));
        HistoryArchive archive = testEngine.plugin.getArchive();
        String a = finishAt(T0);

        now(T0.plus(Duration.ofMinutes(5)));
        assertThat(archive.sweep()).as("still too young").isEmpty();

        now(T0.plus(Duration.ofMinutes(11)));
        assertThat(archive.sweep().orElseThrow())
                .satisfies(batch -> assertThat(testEngine.idsOf(batch)).containsExactly(a));
    }

    @Test
    void aFullWindowContinuesWhereItStoppedAndEveryInstanceIsTakenAtLeastOnce() {
        start(plugin -> plugin.setSweepMaxInstances(2));
        HistoryArchive archive = testEngine.plugin.getArchive();
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(finishAt(T0.plusSeconds(i)));
        }
        now(T0.plusSeconds(60));

        Set<String> taken = new HashSet<>();
        int sweeps = 0;
        for (Optional<Batch> batch = archive.sweep(); batch.isPresent(); batch = archive.sweep()) {
            List<String> ids = testEngine.idsOf(batch.get());
            assertThat(ids).as("window").hasSizeLessThanOrEqualTo(2);
            taken.addAll(ids);
            assertThat(++sweeps).as("the sweep makes progress").isLessThan(20);
        }

        assertThat(taken).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void instancesThatFinishedInTheSameMillisecondAreNotLostAtTheWindowEdge() {
        start(plugin -> plugin.setSweepMaxInstances(2));
        HistoryArchive archive = testEngine.plugin.getArchive();
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            all.add(finishAt(T0)); // the same clock for all four
        }
        now(T0.plusSeconds(60));

        Set<String> taken = new HashSet<>();
        int sweeps = 0;
        for (Optional<Batch> batch = archive.sweep(); batch.isPresent(); batch = archive.sweep()) {
            taken.addAll(testEngine.idsOf(batch.get()));
            assertThat(++sweeps).as("the sweep ends").isLessThan(20);
        }

        assertThat(taken).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void aBatchExceedsTheMaximumOnlyByTheInstancesThatShareOneEndTime() {
        start(plugin -> plugin.setSweepMaxInstances(2));
        HistoryArchive archive = testEngine.plugin.getArchive();
        List<String> tied = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            tied.add(finishAt(T0)); // five instances, one end time, a maximum of two
        }
        String later = finishAt(T0.plusSeconds(1));
        now(T0.plusSeconds(60));

        Batch first = archive.sweep().orElseThrow();

        assertThat(testEngine.idsOf(first))
                .as("the bound: every instance of the shared end time, none after it")
                .containsExactlyInAnyOrderElementsOf(tied);
        assertThat(archive.sweepCursor()).hasValue(T0.plusMillis(1));
        assertThat(testEngine.idsOf(archive.sweep().orElseThrow()))
                .as("the next sweep is back within the maximum")
                .containsExactly(later);
    }

    @Test
    void theStartInstantAndTheFiltersLimitTheSweep() {
        start(plugin -> plugin.setSweepStartFrom(T0.plusSeconds(5).toString()));
        HistoryArchive archive = testEngine.plugin.getArchive();
        finishAt(T0);
        String late = finishAt(T0.plusSeconds(10));
        now(T0.plusSeconds(60));

        assertThat(testEngine.idsOf(archive.sweep().orElseThrow())).containsExactly(late);
        testEngine.close();

        start(plugin -> plugin.setSweepProcessDefinitionKeys("another-process"));
        finishAt(T0);
        now(T0.plusSeconds(60));
        assertThat(testEngine.plugin.getArchive().sweep())
                .as("other process definition key")
                .isEmpty();
        testEngine.close();

        start(plugin -> plugin.setSweepTenantIds("t1"));
        testEngine.deploy("t1");
        finishAt(T0); // no tenant
        String tenant = testEngine.finishedInstance("t1", Variables.createVariables());
        now(T0.plusSeconds(60));
        assertThat(testEngine.idsOf(testEngine.plugin.getArchive().sweep().orElseThrow()))
                .containsExactly(tenant);
    }

    @Test
    void resettingTheCursorTakesOlderInstancesAgain() {
        start(plugin -> {});
        HistoryArchive archive = testEngine.plugin.getArchive();
        String a = finishAt(T0);
        now(T0.plusSeconds(10));
        archive.sweep().orElseThrow();
        assertThat(archive.sweep()).isEmpty();

        archive.resetSweepCursor(T0.minusSeconds(1));

        assertThat(testEngine.idsOf(archive.sweep().orElseThrow())).containsExactly(a);
    }

    @Test
    void aDamagedCursorStopsTheSweepLoudly() {
        start(plugin -> {});
        testEngine.engine.getManagementService().setProperty(Sweeper.CURSOR_PROPERTY, "yesterday");

        assertThatThrownBy(() -> testEngine.plugin.getArchive().sweep())
                .hasStackTraceContaining(Sweeper.CURSOR_PROPERTY)
                .hasStackTraceContaining("not an ISO 8601 instant");
    }

    @Test
    void anExplicitRequestSelectsByIdsAndByCriteria() {
        start(plugin -> {});
        HistoryArchive archive = testEngine.plugin.getArchive();
        String a = finishAt(T0);
        String b = finishAt(T0.plusSeconds(10));
        String c = finishAt(T0.plusSeconds(20));
        now(T0.plusSeconds(60));

        assertThat(testEngine.idsOf(archive.archive(ArchiveRequest.builder()
                                .processInstanceIds(List.of(b))
                                .build())
                        .orElseThrow()))
                .containsExactly(b);
        assertThat(testEngine.idsOf(archive.archive(ArchiveRequest.builder()
                                .finishedBefore(T0.plusSeconds(15))
                                .build())
                        .orElseThrow()))
                .containsExactlyInAnyOrder(a, b);
        assertThat(testEngine.idsOf(archive.archive(ArchiveRequest.builder()
                                .finishedAfter(T0.plusSeconds(5))
                                .limit(1)
                                .build())
                        .orElseThrow()))
                .as("oldest first")
                .containsExactly(b);
        assertThat(testEngine.idsOf(
                        archive.archive(ArchiveRequest.builder().build()).orElseThrow()))
                .containsExactlyInAnyOrder(a, b, c);
        assertThat(archive.archive(ArchiveRequest.builder()
                        .processDefinitionKeys(List.of("another-process"))
                        .build()))
                .isEmpty();
    }

    @Test
    void aRunningInstanceIsNeverSelectedByCriteria() {
        start(plugin -> {});
        testEngine.engine.getRuntimeService().startProcessInstanceByKey("archive-fixture");
        now(T0.plusSeconds(60));

        assertThat(testEngine
                        .plugin
                        .getArchive()
                        .archive(ArchiveRequest.builder().build()))
                .isEmpty();
    }
}
