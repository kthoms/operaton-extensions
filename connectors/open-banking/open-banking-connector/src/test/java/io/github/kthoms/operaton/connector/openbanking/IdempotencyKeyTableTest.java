/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.openbanking.KeyRecorder.Key;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The class "a default idempotency key derived inside an engine job" on a real engine (H2): every fixture runs its
 * calls in one job, whose last element fails, so the engine runs the same job again. For each row (i) the keys of one
 * run are pairwise distinct, and (ii) the second run derives the same keys in the same order; (iii) for the receivers
 * of a signal, a further receiver that starts waiting between the two runs leaves the keys of the others unchanged.
 */
class IdempotencyKeyTableTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deploy() {
        KeyRecorder.Failer.fail = true;
        KeyRecorder.drain();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("idempotency-key-table")
                .addClasspathResource("bpmn/key/row1-mi-task.bpmn")
                .addClasspathResource("bpmn/key/row2-loop.bpmn")
                .addClasspathResource("bpmn/key/row3-mi-call.bpmn")
                .addClasspathResource("bpmn/key/row4-called-twice.bpmn")
                .addClasspathResource("bpmn/key/row5-signal.bpmn")
                .addClasspathResource("bpmn/key/row6-timer-start.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    @AfterEach
    void reset() {
        KeyRecorder.Failer.fail = true;
    }

    private static ProcessInstance start(String key) {
        return engine.getRuntimeService().startProcessInstanceByKey(key);
    }

    private static Supplier<Job> jobOf(ProcessInstance instance) {
        return () -> engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    private static Supplier<Job> timerStartJob() {
        return () -> engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey("key-timer-start")
                .singleResult();
    }

    /** Runs the job once; it fails at its last element, the engine rolls it back. Returns the keys it derived. */
    private static List<Key> failingRun(Supplier<Job> job) {
        String id = job.get().getId();
        assertThatThrownBy(() -> engine.getManagementService().executeJob(id)).hasMessageContaining("planned failure");
        assertThat(job.get().getId()).as("the same job, retried").isEqualTo(id);
        return KeyRecorder.drain();
    }

    /** row, the job of its fixture (started here), the number of keys one run derives. */
    static Stream<Arguments> rows() {
        return Stream.of(
                Arguments.of(
                        "1 parallel multi-instance task",
                        (Supplier<Supplier<Job>>) () -> jobOf(start("key-mi-task")),
                        3),
                Arguments.of(
                        "2 loop back through a gateway", (Supplier<Supplier<Job>>) () -> jobOf(start("key-loop")), 3),
                Arguments.of(
                        "3 parallel multi-instance call activity",
                        (Supplier<Supplier<Job>>) () -> jobOf(start("key-mi-call")),
                        3),
                Arguments.of(
                        "4 called process with a multi-instance task, called twice",
                        (Supplier<Supplier<Job>>) () -> jobOf(start("key-called-twice")),
                        6),
                Arguments.of(
                        "5 signal throw continuing 3 waiting instances",
                        (Supplier<Supplier<Job>>) () -> {
                            for (int i = 0; i < 3; i++) {
                                start("key-signal-receiver");
                            }
                            return jobOf(start("key-signal-thrower"));
                        },
                        3),
                Arguments.of(
                        "6 timer start event whose instance sends twice",
                        (Supplier<Supplier<Job>>) IdempotencyKeyTableTest::timerStartJob,
                        2));
    }

    @ParameterizedTest(name = "row {0}")
    @MethodSource("rows")
    void everyCallOfAJobGetsItsOwnKeyAndTheRetryOfTheJobTheSameKeys(
            String row, Supplier<Supplier<Job>> fixture, int calls) {
        Supplier<Job> job = fixture.get();

        List<Key> first = failingRun(job);
        List<Key> second = failingRun(job);

        List<String> keys = first.stream().map(Key::key).toList();
        assertThat(keys)
                .as("(i) one run, %s", row)
                .hasSize(calls)
                .doesNotContainNull()
                .doesNotHaveDuplicates();
        assertThat(second.stream().map(Key::key).toList())
                .as("(ii) the retry of the job, %s", row)
                .containsExactlyElementsOf(keys);
    }

    /**
     * (iii) for row 5: the receivers of a signal come in the hash order of their subscription ids, so receivers that
     * start waiting between the two runs can reorder the others; their keys must not change. One further receiver is
     * the case of the table; eight make a reordering of the original three (and so the defect of an order-based key)
     * practically certain.
     */
    @ParameterizedTest(name = "{0} further receiver(s)")
    @ValueSource(ints = {1, 8})
    void receiversThatStartWaitingBetweenTwoRunsLeaveTheKeysOfTheOtherReceiversUnchanged(int further) {
        for (int i = 0; i < 3; i++) {
            start("key-signal-receiver");
        }
        Supplier<Job> job = jobOf(start("key-signal-thrower"));
        Map<String, String> first = byInstance(failingRun(job));

        for (int i = 0; i < further; i++) {
            start("key-signal-receiver");
        }
        Map<String, String> second = byInstance(failingRun(job));

        assertThat(first).as("(i) row 5").hasSize(3);
        assertThat(new HashSet<>(first.values())).hasSize(3);
        assertThat(second).as("(iii) row 5").hasSize(3 + further).containsAllEntriesOf(first);
        assertThat(Set.copyOf(second.values())).hasSize(3 + further);
    }

    /** The documented shapes: plain, multi-instance, call activity, and a root that the job created. */
    @Test
    void theKeysHaveTheDocumentedShape() {
        ProcessInstance loop = start("key-loop");
        String loopJob = jobOf(loop).get().getId();
        assertThat(failingRun(jobOf(loop)))
                .extracting(Key::key)
                .containsExactly(
                        "operaton-" + loop.getId() + "-" + loopJob + "-record-1",
                        "operaton-" + loop.getId() + "-" + loopJob + "-record-2",
                        "operaton-" + loop.getId() + "-" + loopJob + "-record-3");

        ProcessInstance task = start("key-mi-task");
        String taskJob = jobOf(task).get().getId();
        assertThat(failingRun(jobOf(task)))
                .extracting(Key::key)
                .containsExactly(
                        "operaton:" + taskJob + ":" + task.getId() + ":key-mi-task#0/record:1",
                        "operaton:" + taskJob + ":" + task.getId() + ":key-mi-task#1/record:1",
                        "operaton:" + taskJob + ":" + task.getId() + ":key-mi-task#2/record:1");

        ProcessInstance call = start("key-mi-call");
        String callJob = jobOf(call).get().getId();
        assertThat(failingRun(jobOf(call)))
                .extracting(Key::key)
                .containsExactly(
                        "operaton:" + callJob + ":" + call.getId() + ":key-mi-call#0/callChild/key-send-child/record:1",
                        "operaton:" + callJob + ":" + call.getId() + ":key-mi-call#1/callChild/key-send-child/record:1",
                        "operaton:" + callJob + ":" + call.getId()
                                + ":key-mi-call#2/callChild/key-send-child/record:1");

        String timerJob = timerStartJob().get().getId();
        assertThat(failingRun(timerStartJob()))
                .extracting(Key::key)
                .containsExactly(
                        "operaton:" + timerJob + ":+key-timer-start:key-timer-start/record:1",
                        "operaton:" + timerJob + ":+key-timer-start:key-timer-start/record:2");
    }

    /** The pass counter is per run of a job: jobs that run at the same time on other threads never share it. */
    @Test
    void jobsRunningAtTheSameTimeCountTheirPassesSeparately() throws Exception {
        KeyRecorder.Failer.fail = false;
        Map<String, String> jobs = new LinkedHashMap<>();
        for (int i = 0; i < 8; i++) {
            ProcessInstance instance = start("key-loop");
            jobs.put(instance.getId(), jobOf(instance).get().getId());
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> runs = new ArrayList<>();
            for (String jobId : jobs.values()) {
                runs.add(pool.submit(() -> {
                    go.await();
                    engine.getManagementService().executeJob(jobId);
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> run : runs) {
                run.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        List<Key> keys = KeyRecorder.drain();
        assertThat(keys).hasSize(24);
        jobs.forEach((instance, job) -> assertThat(keys.stream()
                        .filter(k -> k.processInstanceId().equals(instance))
                        .map(Key::key))
                .containsExactly(
                        "operaton-" + instance + "-" + job + "-record-1",
                        "operaton-" + instance + "-" + job + "-record-2",
                        "operaton-" + instance + "-" + job + "-record-3"));
    }

    private static Map<String, String> byInstance(List<Key> keys) {
        Map<String, String> map = new LinkedHashMap<>();
        keys.forEach(k -> map.put(k.processInstanceId(), k.key()));
        return map;
    }
}
