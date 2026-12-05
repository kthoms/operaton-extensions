/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** The plugin against a real S3 implementation (LocalStack) and a real embedded engine: archive, read back, fail. */
class HistoryArchiveIT {

    private final List<TestEngine> engines = new ArrayList<>();
    private String bucket;

    @BeforeAll
    static void startS3() {
        LocalStackSupport.ensureStarted();
    }

    @AfterEach
    void tearDown() {
        engines.forEach(TestEngine::close);
    }

    private TestEngine start(java.util.function.Consumer<HistoryArchiveS3Plugin> configure) {
        if (bucket == null) {
            bucket = LocalStackSupport.newBucket();
        }
        HistoryArchiveS3Plugin plugin = LocalStackSupport.plugin(bucket);
        configure.accept(plugin);
        TestEngine engine = TestEngine.start(plugin);
        engines.add(engine);
        return engine;
    }

    private static JsonNode byName(JsonNode array, String field, String name) {
        for (JsonNode node : array) {
            if (name.equals(node.get(field).asText())) {
                return node;
            }
        }
        throw new AssertionError("no element with " + field + "=" + name + " in " + array);
    }

    private HeadObjectResponse head(String key) {
        try (S3Client admin = LocalStackSupport.admin()) {
            return admin.headObject(b -> b.bucket(bucket).key(key));
        }
    }

    // ---- the document ------------------------------------------------------------------------

    @Test
    void aBatchArchivesEveryPartOfAFinishedInstanceAndItReadsBackWithoutTheEngineDatabase() throws Exception {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String id = engine.finishedInstance(TestEngine.sampleVariables());

        Batch batch = archive.archive(
                        ArchiveRequest.builder().processInstanceIds(List.of(id)).build())
                .orElseThrow();
        assertThat(archive.isArchived(id))
                .as("nothing happens before the jobs run")
                .isFalse();
        engine.runBatchToEnd(batch);

        assertThat(archive.isArchived(id)).isTrue();
        // the engine database no longer knows the instance: the document alone answers
        engine.engine.getHistoryService().deleteHistoricProcessInstance(id);
        assertThat(engine.engine
                        .getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isZero();

        JsonNode doc = archive.read(id);
        assertThat(doc.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(doc.get("engine").asText()).startsWith("archive-");
        assertThat(doc.get("archivedAt").asText()).endsWith("Z");
        assertThat(doc.get("parts")).extracting(JsonNode::asText).contains("activityInstances", "comments");

        JsonNode instance = doc.get("processInstance");
        assertThat(instance.get("id").asText()).isEqualTo(id);
        assertThat(instance.get("processDefinitionKey").asText()).isEqualTo("archive-fixture");
        assertThat(instance.get("state").asText()).isEqualTo("COMPLETED");
        assertThat(instance.get("businessKey").asText()).startsWith("bk-");
        assertThat(instance.get("endTime").asText()).endsWith("Z");
        assertThat(instance.get("deleteReason").isNull()).isTrue();

        assertThat(doc.get("activityInstances"))
                .extracting(node -> node.get("activityId").asText())
                .containsExactly("start", "charge", "rule", "review", "end");

        assertThat(doc.get("taskInstances")).singleElement().satisfies(task -> {
            assertThat(task.get("name").asText()).isEqualTo("Review");
            assertThat(task.get("assignee").asText()).isEqualTo("bob");
            assertThat(task.get("taskDefinitionKey").asText()).isEqualTo("review");
        });

        JsonNode variables = doc.get("variableInstances");
        assertThat(variables).hasSize(11);
        assertThat(byName(variables, "name", "orderId")
                        .get("typedValue")
                        .get("value")
                        .asText())
                .isEqualTo("A-17");
        JsonNode amount = byName(variables, "name", "amount").get("typedValue");
        assertThat(amount.get("type").asText()).isEqualTo("long");
        assertThat(amount.get("value").asLong()).isEqualTo(250L);
        assertThat(byName(variables, "name", "quantity")
                        .get("typedValue")
                        .get("type")
                        .asText())
                .isEqualTo("integer");
        assertThat(byName(variables, "name", "ratio")
                        .get("typedValue")
                        .get("value")
                        .asDouble())
                .isEqualTo(0.25d);
        assertThat(byName(variables, "name", "express")
                        .get("typedValue")
                        .get("value")
                        .asBoolean())
                .isTrue();
        assertThat(byName(variables, "name", "placedAt")
                        .get("typedValue")
                        .get("value")
                        .asText())
                .isEqualTo("2023-11-14T22:13:20.123Z");
        assertThat(byName(variables, "name", "blob")
                        .get("typedValue")
                        .get("valueBase64")
                        .asText())
                .isEqualTo("AQID");
        JsonNode file = byName(variables, "name", "attachment").get("typedValue");
        assertThat(file.get("filename").asText()).isEqualTo("note.txt");
        assertThat(file.get("mimeType").asText()).isEqualTo("text/plain");
        assertThat(file.get("valueBase64").asText())
                .isEqualTo(java.util.Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8)));
        JsonNode payload = byName(variables, "name", "payload").get("typedValue");
        assertThat(payload.get("type").asText()).isEqualTo("object");
        assertThat(payload.get("objectTypeName").asText()).isEqualTo("java.util.ArrayList");
        assertThat(payload.get("valueSerialized").asText()).isNotBlank();
        assertThat(byName(variables, "name", "nothing")
                        .get("typedValue")
                        .get("value")
                        .isNull())
                .isTrue();
        assertThat(byName(variables, "name", "risk")
                        .get("typedValue")
                        .get("value")
                        .asText())
                .isEqualTo("high");

        assertThat(doc.get("incidents")).singleElement().satisfies(incident -> {
            assertThat(incident.get("incidentType").asText()).isEqualTo("failedJob");
            assertThat(incident.get("resolved").asBoolean()).isTrue();
        });

        assertThat(doc.get("decisionInstances")).singleElement().satisfies(decision -> {
            assertThat(decision.get("decisionDefinitionKey").asText()).isEqualTo("fixture-rule");
            assertThat(decision.get("inputs"))
                    .singleElement()
                    .satisfies(input -> assertThat(
                                    input.get("typedValue").get("value").asLong())
                            .isEqualTo(250L));
            assertThat(decision.get("outputs")).singleElement().satisfies(output -> {
                assertThat(output.get("variableName").asText()).isEqualTo("risk");
                assertThat(output.get("typedValue").get("value").asText()).isEqualTo("high");
            });
        });

        assertThat(doc.get("userOperationLog")).anySatisfy(entry -> {
            assertThat(entry.get("userId").asText()).isEqualTo("admin");
            assertThat(entry.get("property").asText()).isEqualTo("assignee");
            assertThat(entry.get("newValue").asText()).isEqualTo("bob");
        });
        assertThat(doc.get("jobLog")).anySatisfy(log -> {
            assertThat(log.get("failureLog").asBoolean()).isTrue();
            assertThat(log.get("jobExceptionMessage").asText()).contains("charge failed");
        });
        assertThat(doc.get("externalTaskLog")).isEmpty();
        assertThat(doc.get("comments"))
                .singleElement()
                .satisfies(
                        comment -> assertThat(comment.get("message").asText()).isEqualTo("looks fine"));
    }

    @Test
    void theObjectIsStoredCompressedUnderAKeyThatNeedsOnlyTheIdWithAChecksum() throws Exception {
        TestEngine engine = start(plugin -> plugin.setPrefix("archive/operaton"));
        HistoryArchive archive = engine.plugin.getArchive();
        String id = engine.finishedInstance(Variables.createVariables());

        ArchiveResult result = archive.archiveNow(id);

        assertThat(result.written()).isTrue();
        assertThat(result.bucket()).isEqualTo(bucket);
        assertThat(result.key())
                .isEqualTo("archive/operaton/" + id + ".json.gz")
                .isEqualTo(archive.key(id));
        HeadObjectResponse head = head(result.key());
        assertThat(head.contentType()).isEqualTo("application/gzip");
        assertThat(head.contentLength()).isEqualTo(result.sizeBytes());
        assertThat(head.metadata())
                .containsEntry("process-instance-id", id)
                .containsEntry("schema-version", "1")
                .containsKey("sha256");
        byte[] stored;
        try (S3Client admin = LocalStackSupport.admin()) {
            stored = admin.getObjectAsBytes(b -> b.bucket(bucket).key(result.key()))
                    .asByteArray();
        }
        assertThat(new String(
                        new GZIPInputStream(new ByteArrayInputStream(stored)).readAllBytes(), StandardCharsets.UTF_8))
                .startsWith("{\"schemaVersion\":1");
        assertThat(archive.readJson(id)).startsWith("{\"schemaVersion\":1".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aPlainJsonArchiveIsReadByAnEngineThatCompresses() {
        TestEngine plain = start(plugin -> plugin.setCompression("NONE"));
        String id = plain.finishedInstance(Variables.createVariables());
        ArchiveResult result = plain.plugin.getArchive().archiveNow(id);
        assertThat(result.key()).endsWith(id + ".json");
        assertThat(head(result.key()).contentType()).isEqualTo("application/json");

        TestEngine gzip = start(plugin -> {});

        assertThat(gzip.plugin.getArchive().isArchived(id)).isTrue();
        assertThat(gzip.plugin
                        .getArchive()
                        .read(id)
                        .get("processInstance")
                        .get("id")
                        .asText())
                .isEqualTo(id);
    }

    @Test
    void thePartsOptionLimitsTheDocument() {
        TestEngine engine = start(plugin -> plugin.setParts("TASKS"));
        String id = engine.finishedInstance(TestEngine.sampleVariables());

        engine.plugin.getArchive().archiveNow(id);
        JsonNode doc = engine.plugin.getArchive().read(id);

        assertThat(doc.get("parts")).extracting(JsonNode::asText).containsExactly("taskInstances");
        assertThat(doc.has("taskInstances")).isTrue();
        assertThat(doc.has("variableInstances")).isFalse();
        assertThat(doc.has("activityInstances")).isFalse();
        assertThat(doc.has("processInstance"))
                .as("the process instance is always there")
                .isTrue();
    }

    // ---- idempotence -------------------------------------------------------------------------

    @Test
    void archivingTwiceKeepsTheFirstDocument() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String id = engine.finishedInstance(Variables.createVariables());

        ArchiveResult first = archive.archiveNow(id);
        HeadObjectResponse before = head(first.key());
        ArchiveResult second = archive.archiveNow(id);

        assertThat(first.written()).isTrue();
        assertThat(second.written()).isFalse();
        assertThat(second.key()).isEqualTo(first.key());
        assertThat(second.sizeBytes()).isEqualTo(first.sizeBytes());
        assertThat(head(first.key()).eTag()).isEqualTo(before.eTag());
        assertThat(head(first.key()).lastModified()).isEqualTo(before.lastModified());
    }

    @Test
    void aBatchOverInstancesThatAreArchivedAlreadyChangesNothingAndNeedsNoHistory() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String id = engine.finishedInstance(Variables.createVariables());
        archive.archiveNow(id);
        HeadObjectResponse before = head(archive.key(id));
        engine.engine.getHistoryService().deleteHistoricProcessInstance(id);

        Batch batch = archive.archive(
                        ArchiveRequest.builder().processInstanceIds(List.of(id)).build())
                .orElseThrow();
        engine.runBatchToEnd(batch);

        assertThat(head(archive.key(id)).eTag()).isEqualTo(before.eTag());
        assertThat(engine.engine.getManagementService().createBatchQuery().count())
                .as("the batch completed")
                .isZero();
    }

    @Test
    void overwriteReplacesTheDocument() {
        TestEngine engine = start(plugin -> plugin.setOverwrite(true));
        HistoryArchive archive = engine.plugin.getArchive();
        String id = engine.finishedInstance(Variables.createVariables());

        ArchiveResult first = archive.archiveNow(id);
        ArchiveResult second = archive.archiveNow(id);

        assertThat(first.written()).isTrue();
        assertThat(second.written()).isTrue();
    }

    // ---- reading -----------------------------------------------------------------------------

    @Test
    void aMissingArchiveIsReportedNotInvented() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();

        assertThat(archive.isArchived("no-such-instance")).isFalse();
        assertThatThrownBy(() -> archive.read("no-such-instance"))
                .isInstanceOf(ArchiveNotFoundException.class)
                .hasMessageContaining("No archive of process instance no-such-instance")
                .hasMessageContaining(bucket)
                .extracting(e -> ((ArchiveNotFoundException) e).getProcessInstanceId())
                .isEqualTo("no-such-instance");
        assertThatThrownBy(() -> archive.read("../escape")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> archive.read(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTamperedArchiveIsRefused() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String id = engine.finishedInstance(Variables.createVariables());
        archive.archiveNow(id);
        try (S3Client admin = LocalStackSupport.admin()) {
            admin.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(archive.key(id))
                            .metadata(Map.of("sha256", "0".repeat(64)))
                            .build(),
                    RequestBody.fromBytes("tampered".getBytes(StandardCharsets.UTF_8)));
        }

        assertThatThrownBy(() -> archive.read(id))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("is corrupt")
                .hasMessageContaining(id);
    }

    @Test
    void anObjectWithoutAChecksumIsRefused() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        try (S3Client admin = LocalStackSupport.admin()) {
            admin.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(archive.key("copied"))
                            .build(),
                    RequestBody.fromBytes("{}".getBytes(StandardCharsets.UTF_8)));
        }

        assertThatThrownBy(() -> archive.read("copied"))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("integrity cannot be checked");
    }

    // ---- failures reach the engine -----------------------------------------------------------

    @Test
    void aRunningInstanceFailsItsJobAndEndsAsAnIncident() {
        TestEngine engine = start(plugin -> {});
        ManagementService management = engine.engine.getManagementService();
        String running = engine.engine
                .getRuntimeService()
                .startProcessInstanceByKey("archive-fixture")
                .getId();
        Batch batch = engine.plugin
                .getArchive()
                .archive(ArchiveRequest.builder()
                        .processInstanceIds(List.of(running))
                        .build())
                .orElseThrow();
        for (Job seed : engine.jobs(batch.getSeedJobDefinitionId())) {
            management.executeJob(seed.getId());
        }
        Job job = engine.jobs(batch.getBatchJobDefinitionId()).get(0);

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> management.executeJob(job.getId()))
                    .isInstanceOf(HistoryArchiveException.class)
                    .hasStackTraceContaining("has not finished")
                    .hasStackTraceContaining(running);
        }

        assertThat(management.createJobQuery().jobId(job.getId()).singleResult().getRetries())
                .isZero();
        assertThat(engine.engine
                        .getRuntimeService()
                        .createIncidentQuery()
                        .configuration(job.getId())
                        .count())
                .as("an incident tells the operator")
                .isEqualTo(1);
        assertThat(management.getJobExceptionStacktrace(job.getId())).contains("has not finished");
        assertThat(engine.plugin.getArchive().isArchived(running)).isFalse();
    }

    @Test
    void oneFailingInstanceDoesNotKeepTheOthersFromBeingArchived() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String good = engine.finishedInstance(Variables.createVariables());
        Batch batch = archive.archive(ArchiveRequest.builder()
                        .processInstanceIds(List.of("missing-1", good))
                        .build())
                .orElseThrow();

        assertThatThrownBy(() -> engine.runBatchToEnd(batch))
                .isInstanceOf(HistoryArchiveException.class)
                .hasStackTraceContaining("Archiving 1 of 2 process instances failed")
                .hasStackTraceContaining("missing-1")
                .hasStackTraceContaining("has no history to archive");

        assertThat(archive.isArchived(good)).isTrue();
    }

    @Test
    void historyThatCleanupRemovedBeforeArchivingIsAFailureNotASilentSkip() {
        TestEngine engine = start(plugin -> {});
        String id = engine.finishedInstance(Variables.createVariables());
        engine.engine.getHistoryService().deleteHistoricProcessInstance(id);

        assertThatThrownBy(() -> engine.plugin.getArchive().archiveNow(id))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("history cleanup")
                .hasMessageContaining(id);
    }

    @Test
    void anUnreachableBucketFailsTheJobWithTheS3Error() {
        TestEngine engine = start(plugin -> {
            plugin.setBucket("bucket-that-does-not-exist");
            plugin.setVerifyBucketOnStart(false);
        });
        String id = engine.finishedInstance(Variables.createVariables());
        Batch batch = engine.plugin
                .getArchive()
                .archive(
                        ArchiveRequest.builder().processInstanceIds(List.of(id)).build())
                .orElseThrow();

        assertThatThrownBy(() -> engine.runBatchToEnd(batch))
                .isInstanceOf(HistoryArchiveException.class)
                .hasStackTraceContaining("bucket-that-does-not-exist")
                .hasStackTraceContaining(id);
    }

    @Test
    void aMissingBucketIsAFailureOnTheReadPathNotAMissingArchive() {
        TestEngine engine = start(plugin -> {
            plugin.setBucket("bucket-that-does-not-exist");
            plugin.setVerifyBucketOnStart(false);
        });
        HistoryArchive archive = engine.plugin.getArchive();

        assertThatThrownBy(() -> archive.isArchived("any-instance"))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("bucket-that-does-not-exist")
                .hasMessageContaining("NoSuchBucket");
        assertThatThrownBy(() -> archive.read("any-instance"))
                .isInstanceOf(HistoryArchiveException.class)
                .isNotInstanceOf(ArchiveNotFoundException.class)
                .hasMessageContaining("NoSuchBucket");
        assertThatThrownBy(() -> archive.readJson("any-instance"))
                .isInstanceOf(HistoryArchiveException.class)
                .isNotInstanceOf(ArchiveNotFoundException.class);
    }

    // ---- authorization: the document never depends on who archives --------------------------

    /** Turns authorization on and authenticates "operator", who may create batches and nothing else. */
    private static void asOperatorWhoMayOnlyCreateBatches(TestEngine engine) {
        Authorization grant =
                engine.engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
        grant.setUserId("operator");
        grant.setResource(Resources.BATCH);
        grant.setResourceId(Authorization.ANY);
        grant.addPermission(Permissions.CREATE);
        engine.engine.getAuthorizationService().saveAuthorization(grant);
        ((ProcessEngineConfigurationImpl) engine.engine.getProcessEngineConfiguration()).setAuthorizationEnabled(true);
        engine.engine.getIdentityService().setAuthentication("operator", List.of(), List.of());
    }

    private static void anonymous(TestEngine engine) {
        engine.engine.getIdentityService().clearAuthentication();
        ((ProcessEngineConfigurationImpl) engine.engine.getProcessEngineConfiguration()).setAuthorizationEnabled(false);
    }

    /** Every part the fixture produces is in the document, decisions and logs included. */
    private static void assertComplete(JsonNode doc) {
        assertThat(doc.get("activityInstances")).isNotEmpty();
        assertThat(doc.get("taskInstances")).hasSize(1);
        assertThat(doc.get("variableInstances")).hasSize(11);
        assertThat(doc.get("incidents")).hasSize(1);
        assertThat(doc.get("decisionInstances"))
                .singleElement()
                .satisfies(decision -> assertThat(
                                decision.get("decisionDefinitionKey").asText())
                        .isEqualTo("fixture-rule"));
        assertThat(doc.get("userOperationLog")).isNotEmpty();
        assertThat(doc.get("jobLog")).isNotEmpty();
        assertThat(doc.get("comments")).hasSize(1);
    }

    @Test
    void archiveNowByAUserWhoMayOnlyCreateBatchesWritesTheWholeDocumentOfATenantsInstance() {
        TestEngine engine = start(plugin -> {});
        engine.deploy("t1");
        String id = engine.finishedInstance("t1", TestEngine.sampleVariables());
        HistoryArchive archive = engine.plugin.getArchive();
        asOperatorWhoMayOnlyCreateBatches(engine);
        try {
            assertThat(archive.archiveNow(id).written()).isTrue();
        } finally {
            anonymous(engine);
        }

        assertComplete(archive.read(id));
    }

    @Test
    void aBatchJobThatAnAuthenticatedUserRunsArchivesTheWholeDocument() {
        TestEngine engine = start(plugin -> {});
        engine.deploy("t1");
        String id = engine.finishedInstance("t1", TestEngine.sampleVariables());
        HistoryArchive archive = engine.plugin.getArchive();
        Batch batch = archive.archive(
                        ArchiveRequest.builder().processInstanceIds(List.of(id)).build())
                .orElseThrow();
        ManagementService management = engine.engine.getManagementService();
        List<Job> seed = engine.jobs(batch.getSeedJobDefinitionId());
        management.executeJob(seed.get(0).getId());
        List<Job> archiveJobs = engine.jobs(batch.getBatchJobDefinitionId());

        asOperatorWhoMayOnlyCreateBatches(engine);
        try {
            archiveJobs.forEach(job -> management.executeJob(job.getId()));
        } finally {
            anonymous(engine);
        }

        assertComplete(archive.read(id));
    }

    @Test
    void theEngineDoesNotStartWhenTheBucketIsMissing() {
        HistoryArchiveS3Plugin plugin = LocalStackSupport.plugin("bucket-that-does-not-exist");

        assertThatThrownBy(() -> TestEngine.start(plugin))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("Cannot access bucket")
                .hasMessageContaining("bucket-that-does-not-exist");
    }

    // ---- the sweep end to end ----------------------------------------------------------------

    @Test
    void aSweepArchivesWhatFinishedAndTheNextSweepOnlyWhatIsNew() {
        TestEngine engine = start(plugin -> {});
        HistoryArchive archive = engine.plugin.getArchive();
        String a = engine.finishedInstance(Variables.createVariables());
        String b = engine.finishedInstance(Variables.createVariables());
        await().pollDelay(Duration.ofMillis(50)).atMost(Duration.ofSeconds(5)).until(() -> true);

        engine.runBatchToEnd(archive.sweep().orElseThrow());

        assertThat(archive.isArchived(a)).isTrue();
        assertThat(archive.isArchived(b)).isTrue();
        assertThat(archive.sweep()).isEmpty();
        String c = engine.finishedInstance(Variables.createVariables());
        Batch next = archive.sweep().orElseThrow();
        assertThat(engine.idsOf(next)).contains(c);
        engine.runBatchToEnd(next);
        assertThat(archive.isArchived(c)).isTrue();
    }

    @Test
    void aBatchOfSeveralJobsArchivesEveryInstance() {
        TestEngine engine = start(plugin -> {
            plugin.setInstancesPerJob(2);
            plugin.setJobsPerSeed(1);
        });
        HistoryArchive archive = engine.plugin.getArchive();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(engine.finishedInstance(Variables.createVariables()));
        }

        Batch batch = archive.archive(
                        ArchiveRequest.builder().processInstanceIds(ids).build())
                .orElseThrow();
        assertThat(batch.getTotalJobs()).isEqualTo(3);
        engine.runBatchToEnd(batch);

        assertThat(ids).allSatisfy(id -> assertThat(archive.isArchived(id)).isTrue());
    }
}
