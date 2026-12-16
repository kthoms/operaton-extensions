/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.task.Task;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

/**
 * The plugin driven only by the job executor, as in production: the sweep timer creates the batch,
 * the seed and execution jobs run on the executor's threads, a failed job is retried.
 */
class JobExecutorIT {

    private static final Duration WAIT = Duration.ofSeconds(120);

    private TestEngine engine;

    @BeforeAll
    static void startS3() {
        LocalStackSupport.ensureStarted();
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close();
        }
    }

    private TestEngine start(String bucket, boolean verify) {
        return start(bucket, verify, plugin -> {});
    }

    private TestEngine start(
            String bucket, boolean verify, java.util.function.Consumer<HistoryArchiveS3Plugin> configure) {
        HistoryArchiveS3Plugin plugin = LocalStackSupport.plugin(bucket);
        configure.accept(plugin);
        plugin.setSweepInterval("PT1S");
        plugin.setVerifyBucketOnStart(verify);
        engine = TestEngine.start(plugin, configuration -> configuration.setJobExecutorActivate(true));
        return engine;
    }

    /** Starts the fixture process and completes its task; the executor runs the async service task. */
    private String finishOnTheExecutor() {
        String id = engine.engine
                .getRuntimeService()
                .startProcessInstanceByKey("archive-fixture", "bk-" + UUID.randomUUID())
                .getId();
        await().atMost(WAIT)
                .pollInterval(Duration.ofMillis(200))
                .until(() -> engine.engine
                                .getTaskService()
                                .createTaskQuery()
                                .processInstanceId(id)
                                .count()
                        == 1);
        Task task = engine.engine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(id)
                .singleResult();
        engine.engine.getTaskService().complete(task.getId());
        return id;
    }

    @Test
    void theScheduledSweepArchivesFinishedInstancesWithoutAnyCallFromTheApplication() {
        start(LocalStackSupport.newBucket(), true);
        HistoryArchive archive = engine.plugin.getArchive();
        String id = finishOnTheExecutor();

        await().atMost(WAIT).pollInterval(Duration.ofMillis(500)).until(() -> archive.isArchived(id));

        JsonNode doc = archive.read(id);
        assertThat(doc.get("processInstance").get("id").asText()).isEqualTo(id);
        assertThat(doc.get("activityInstances")).hasSize(5);
        await().atMost(WAIT).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            assertThat(engine.engine.getManagementService().createBatchQuery().count())
                    .as("the batch is done")
                    .isZero();
            assertThat(engine.engine
                            .getHistoryService()
                            .createHistoricBatchQuery()
                            .type("history-archive-s3")
                            .completed(true)
                            .count())
                    .isGreaterThanOrEqualTo(1);
        });
        assertThat(engine.sweepTimers()).as("the chain goes on, once").hasSize(1);
        assertThat(archive.sweepCursor()).isPresent();
    }

    @Test
    void aFailedArchiveJobEndsAsAnIncidentAndRunsAgainWhenTheOperatorRetriesIt() {
        String bucket = "late-" + UUID.randomUUID().toString().substring(0, 8);
        start(bucket, false);
        HistoryArchive archive = engine.plugin.getArchive();
        ManagementService management = engine.engine.getManagementService();
        String id = finishOnTheExecutor();

        // the bucket does not exist: the executor retries the job until its retries are used up
        await().atMost(WAIT)
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(engine.engine
                                .getRuntimeService()
                                .createIncidentQuery()
                                .incidentType("failedJob")
                                .list())
                        .anySatisfy(incident ->
                                assertThat(incident.getIncidentMessage()).contains(bucket)));
        Incident incident =
                engine.engine.getRuntimeService().createIncidentQuery().incidentType("failedJob").list().stream()
                        .filter(candidate -> candidate.getIncidentMessage().contains(bucket))
                        .findFirst()
                        .orElseThrow();
        assertThatThrownBy(() -> archive.isArchived(id))
                .as("a missing bucket is a failure, not 'not archived'")
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("NoSuchBucket");
        assertThat(management
                        .createJobQuery()
                        .jobId(incident.getConfiguration())
                        .singleResult()
                        .getRetries())
                .isZero();

        try (S3Client admin = LocalStackSupport.admin()) {
            admin.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
        }
        management.setJobRetries(incident.getConfiguration(), 3);

        await().atMost(WAIT).pollInterval(Duration.ofMillis(500)).until(() -> archive.isArchived(id));
        assertThat(archive.read(id).get("processInstance").get("id").asText()).isEqualTo(id);
    }

    @Test
    void anArchiveOverTheLimitFailsTheExecutorsJobAndEndsAsAnIncidentWithTheHistoryKept() {
        start(LocalStackSupport.newBucket(), true, plugin -> plugin.setMaxArchiveSize(1024));
        HistoryArchive archive = engine.plugin.getArchive();
        String id = finishOnTheExecutor();

        await().atMost(WAIT)
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(engine.engine
                                .getRuntimeService()
                                .createIncidentQuery()
                                .incidentType("failedJob")
                                .list())
                        .anySatisfy(incident ->
                                assertThat(incident.getIncidentMessage()).contains("max-archive-size")));
        assertThat(archive.isArchived(id)).as("nothing was written").isFalse();
        assertThat(engine.engine
                        .getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .as("the history stays in the database")
                .isEqualTo(1);
    }
}
