/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.camunda.bpm.engine.batch.Batch;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.camunda.community.batch.CustomBatchBuilder;
import org.camunda.community.batch.CustomBatchJobHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.batch.history.HistoricBatch;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;

/**
 * The released camunda-platform-7-custom-batch-core 1.20.1 on Operaton, through the bridge: the extension's handler
 * is registered with Operaton's batch and job handler maps, a batch it creates runs under Operaton's job executor
 * (seed, batch and monitor jobs), and each item is handled exactly once.
 */
class BatchVerificationTest {

    static final String TYPE = "verification-batch";
    static final Duration TIMEOUT = Duration.ofSeconds(60);
    static final Duration POLL = Duration.ofMillis(100);

    private final List<ProcessEngine> engines = new ArrayList<>();

    @AfterEach
    void closeEngines() {
        engines.forEach(ProcessEngine::close);
    }

    /** The handler under test: collects the items it handles; throws for the items listed in {@link #failFor}. */
    static final class RecordingHandler extends CustomBatchJobHandler<Integer> {
        final Queue<Integer> handled;
        final Queue<Integer> attempts = new ConcurrentLinkedQueue<>();
        final Set<Integer> failFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
        final AtomicReference<Runnable> beforeFailure = new AtomicReference<>(() -> {});

        RecordingHandler(Queue<Integer> handled) {
            this.handled = handled;
        }

        @Override
        public String getType() {
            return TYPE;
        }

        @Override
        public void execute(List<Integer> items, CommandContext commandContext) {
            for (Integer item : items) {
                attempts.add(item);
                if (failFor.contains(item)) {
                    beforeFailure.get().run();
                    throw new IllegalStateException("item " + item + " failed");
                }
                handled.add(item);
            }
        }
    }

    /**
     * Records, in {@code postInit} (the configuration is finished, the engine is not yet built), what the maps hold.
     */
    static final class MapsProbe extends AbstractProcessEnginePlugin {
        volatile boolean inBatchHandlers;
        volatile boolean inJobHandlers;
        volatile Object batchHandler;
        volatile Object jobHandler;

        @Override
        public void postInit(ProcessEngineConfigurationImpl configuration) {
            inBatchHandlers = configuration.getBatchHandlers().containsKey(TYPE);
            inJobHandlers = configuration.getJobHandlers().containsKey(TYPE);
            batchHandler = configuration.getBatchHandlers().get(TYPE);
            jobHandler = configuration.getJobHandlers().get(TYPE);
        }
    }

    private ProcessEngine start(boolean jobExecutorActivate, RecordingHandler handler) {
        ProcessEngine engine = BatchEngines.start("batch", null, jobExecutorActivate, null, handler);
        engines.add(engine);
        return engine;
    }

    private static void startExecutor(ProcessEngine engine) {
        ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getJobExecutor()
                .start();
    }

    private static List<Integer> items(int count) {
        return IntStream.rangeClosed(1, count).boxed().toList();
    }

    private static Batch createBatch(
            ProcessEngine engine, RecordingHandler handler, List<Integer> items, int jobsPerSeed, int invocations) {
        return CustomBatchBuilder.<Integer>of(items)
                .configuration(BatchEngines.foreign(engine).getProcessEngineConfiguration())
                .jobHandler(handler)
                .jobsPerSeed(jobsPerSeed)
                .invocationsPerBatchJob(invocations)
                .create();
    }

    private static void awaitNoJobLeft(ProcessEngine engine) {
        await().atMost(TIMEOUT).pollInterval(POLL).untilAsserted(() -> {
            assertThat(engine.getManagementService().createJobQuery().count()).isZero();
            assertThat(engine.getManagementService().createBatchQuery().count()).isZero();
        });
    }

    @Test
    void handlerRegisteredInOperatonMapsBeforeEngineBuild() {
        MapsProbe probe = new MapsProbe();
        ProcessEngine engine = BatchEngines.start(
                "batch-maps", null, false, probe, new RecordingHandler(new ConcurrentLinkedQueue<>()));
        engines.add(engine);

        assertThat(probe.inBatchHandlers).as("batchHandlers holds %s", TYPE).isTrue();
        assertThat(probe.inJobHandlers).as("jobHandlers holds %s", TYPE).isTrue();
        assertThat(probe.batchHandler).isInstanceOf(org.operaton.bpm.engine.impl.batch.BatchJobHandler.class);
        assertThat(((org.operaton.bpm.engine.impl.batch.BatchJobHandler<?>) probe.batchHandler).getType())
                .isEqualTo(TYPE);
        assertThat(probe.jobHandler).isSameAs(probe.batchHandler);
    }

    @Test
    void customBatchRunsToCompletionUnderJobExecutor() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        ProcessEngine engine = start(false, handler);

        List<Integer> input = items(10);
        Batch batch = createBatch(engine, handler, input, 3, 1);
        assertThat(batch.getType()).isEqualTo(TYPE);
        assertThat(batch.getTotalJobs()).isEqualTo(10);
        assertThat(batch.getSeedJobDefinitionId()).isNotNull();
        startExecutor(engine);

        awaitNoJobLeft(engine);

        assertThat(handled).hasSize(10);
        assertThat(new HashSet<>(handled)).isEqualTo(new HashSet<>(input));
        // 10 batch jobs, 3 per seed run: seed runs at 3, 6, 9 and 10 jobs created
        long seedRuns = engine.getHistoryService()
                .createHistoricJobLogQuery()
                .jobDefinitionId(batch.getSeedJobDefinitionId())
                .successLog()
                .count();
        assertThat(seedRuns).isEqualTo(4);
        HistoricBatch historic = engine.getHistoryService()
                .createHistoricBatchQuery()
                .batchId(batch.getId())
                .singleResult();
        assertThat(historic.getEndTime()).isNotNull();
        assertThat(historic.getEndTime()).isAfterOrEqualTo(historic.getStartTime());
    }

    @Test
    void itemListLargerThanBatchSize() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        ProcessEngine engine = start(false, handler);

        createBatch(engine, handler, items(2), 5, 1);
        startExecutor(engine);

        awaitNoJobLeft(engine);
        assertThat(handled).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void emptyItemListCreatesABatchWithoutJobsThatEnds() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        ProcessEngine engine = start(false, handler);

        Batch batch = createBatch(engine, handler, List.of(), 3, 1);
        assertThat(batch.getTotalJobs()).isZero();
        startExecutor(engine);

        awaitNoJobLeft(engine);
        assertThat(handled).isEmpty();
        assertThat(engine.getHistoryService()
                        .createHistoricBatchQuery()
                        .batchId(batch.getId())
                        .singleResult()
                        .getEndTime())
                .isNotNull();
    }

    @Test
    void failingItemCreatesIncidentAndOtherJobsComplete() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        handler.failFor.add(5);
        ProcessEngine engine = start(false, handler);

        createBatch(engine, handler, items(10), 3, 1);
        startExecutor(engine);

        await().atMost(TIMEOUT).pollInterval(POLL).untilAsserted(() -> {
            assertThat(handled).hasSize(9);
            assertThat(engine.getRuntimeService().createIncidentQuery().count()).isEqualTo(1);
        });
        assertThat(handled).doesNotContain(5);
        assertThat(new HashSet<>(handled)).hasSize(9);

        Incident incident = engine.getRuntimeService().createIncidentQuery().singleResult();
        assertThat(incident.getIncidentType()).isEqualTo("failedJob");
        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(incident.getConfiguration())
                .singleResult();
        assertThat(failed).isNotNull();
        assertThat(failed.getRetries()).isZero();
        assertThat(failed.getExceptionMessage()).contains("item 5 failed");
        assertThat(handler.attempts.stream().filter(item -> item == 5).count()).isEqualTo(1);

        handler.failFor.clear();
        engine.getManagementService().setJobRetries(failed.getId(), 1);
        awaitNoJobLeft(engine);

        assertThat(handled.stream().filter(item -> item == 5).count()).isEqualTo(1);
        assertThat(handled).hasSize(10);
        assertThat(new HashSet<>(handled)).isEqualTo(new HashSet<>(items(10)));
    }

    @Test
    void handlerExceptionRollsBackItsWrites() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        handler.failFor.add(1);
        ProcessEngine engine = start(false, handler);
        engine.getRepositoryService()
                .createDeployment()
                .addString("wait.bpmn", """
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     targetNamespace="http://operaton.org/test">
                          <process id="wait" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="task"/>
                            <userTask id="task"/>
                            <sequenceFlow id="f2" sourceRef="task" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """)
                .deploy();
        String processInstanceId =
                engine.getRuntimeService().startProcessInstanceByKey("wait").getId();
        // the handler writes through the Camunda 7 view of the engine, inside the batch job's transaction
        org.camunda.bpm.engine.RuntimeService foreignRuntime =
                BatchEngines.foreign(engine).getRuntimeService();
        handler.beforeFailure.set(() -> foreignRuntime.setVariable(processInstanceId, "written", "by the handler"));

        createBatch(engine, handler, items(1), 3, 1);
        startExecutor(engine);

        await().atMost(TIMEOUT)
                .pollInterval(POLL)
                .untilAsserted(() -> assertThat(
                                engine.getRuntimeService().createIncidentQuery().count())
                        .isEqualTo(1));
        assertThat(handler.attempts).containsExactly(1);
        assertThat(engine.getRuntimeService().getVariable(processInstanceId, "written"))
                .as("the write of the failed batch job is rolled back")
                .isNull();
    }

    @Test
    void deletingBatchRemovesItsJobs() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        ProcessEngine engine = start(false, handler);

        Batch batch = createBatch(engine, handler, items(6), 6, 1);
        // run the seed job by hand: the six batch jobs exist, none has run
        Job seed = engine.getManagementService()
                .createJobQuery()
                .jobDefinitionId(batch.getSeedJobDefinitionId())
                .singleResult();
        engine.getManagementService().executeJob(seed.getId());
        long batchJobs = engine.getManagementService()
                .createJobQuery()
                .jobDefinitionId(engine.getManagementService()
                        .createBatchQuery()
                        .singleResult()
                        .getBatchJobDefinitionId())
                .count();
        assertThat(batchJobs).isEqualTo(6);
        assertThat(byteArrays(engine))
                .as("one configuration per batch job and the batch's own")
                .isPositive();

        engine.getManagementService().deleteBatch(batch.getId(), true);

        assertThat(engine.getManagementService().createJobQuery().count()).isZero();
        assertThat(engine.getManagementService().createBatchQuery().count()).isZero();
        assertThat(byteArrays(engine)).as("no configuration is left").isZero();
        assertThat(handled).isEmpty();
    }

    private static long byteArrays(ProcessEngine engine) {
        Map<String, Long> counts = engine.getManagementService().getTableCount();
        return counts.entrySet().stream()
                .filter(entry -> entry.getKey().toUpperCase().endsWith("GE_BYTEARRAY"))
                .mapToLong(Map.Entry::getValue)
                .sum();
    }

    @Test
    void suspendedBatchRunsNoJobUntilActivated() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        RecordingHandler handler = new RecordingHandler(handled);
        ProcessEngine engine = start(false, handler);

        Batch batch = createBatch(engine, handler, items(4), 4, 1);
        engine.getManagementService().suspendBatchById(batch.getId());
        startExecutor(engine);

        await().during(Duration.ofSeconds(3)).atMost(TIMEOUT).pollInterval(POLL).untilAsserted(() -> {
            assertThat(handled).isEmpty();
            assertThat(engine.getManagementService()
                            .createBatchQuery()
                            .singleResult()
                            .isSuspended())
                    .isTrue();
        });

        engine.getManagementService().activateBatchById(batch.getId());
        awaitNoJobLeft(engine);
        assertThat(handled).containsExactlyInAnyOrder(1, 2, 3, 4);
    }

    @Test
    void batchSurvivesEngineRestart(@TempDir Path directory) {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        String jdbcUrl = "jdbc:h2:file:" + directory.resolve("batch").toAbsolutePath() + ";DB_CLOSE_ON_EXIT=FALSE";

        RecordingHandler first = new RecordingHandler(handled);
        ProcessEngine firstEngine = BatchEngines.start("batch-first", jdbcUrl, false, null, first);
        Batch batch = createBatch(firstEngine, first, items(10), 3, 1);
        assertThat(batch.getTotalJobs()).isEqualTo(10);
        firstEngine.close();
        assertThat(handled).isEmpty();

        RecordingHandler second = new RecordingHandler(handled);
        MapsProbe probe = new MapsProbe();
        // The executor starts after buildProcessEngine() returns, as Operaton's Spring Boot starter does. With
        // jobExecutorActivate=true, ProcessEngineImpl's constructor starts the executor before buildProcessEngine()
        // assigns the configuration's processEngine field; a job already due (the seed job persisted above) can run in
        // that window, and StringUtil.toByteArray fails on the null engine in Operaton's own code as well (also in its
        // failed-job listener, so the job stays locked for the whole lock time). That race is the engine's, on every
        // minor and without the bridge.
        ProcessEngine secondEngine = BatchEngines.start("batch-second", jdbcUrl, false, probe, second);
        engines.add(secondEngine);
        assertThat(probe.inBatchHandlers).isTrue();
        assertThat(probe.inJobHandlers).isTrue();
        startExecutor(secondEngine);

        awaitNoJobLeft(secondEngine);
        assertThat(handled).hasSize(10);
        assertThat(new HashSet<>(handled)).isEqualTo(new HashSet<>(items(10)));
        assertThat(second.attempts).hasSize(10);
        assertThat(first.attempts).isEmpty();
    }
}
