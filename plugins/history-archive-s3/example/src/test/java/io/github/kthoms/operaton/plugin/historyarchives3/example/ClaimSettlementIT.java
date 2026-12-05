/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchive;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Date;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Settles claims end to end (PostgreSQL engine, real S3 implementation): the archive sweep runs on the job
 * executor, the history cleanup then removes the claim from the engine database, and the service desk still
 * reads the claim's history from S3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ClaimSettlementIT {

    private static final String BUCKET = "claims-history";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static LocalStackContainer s3 =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("s3");

    @DynamicPropertySource
    static void archiveProperties(DynamicPropertyRegistry registry) {
        // the plugin checks the bucket when the engine starts, so it must exist before the context does
        try (S3Client admin = S3Client.builder()
                .endpointOverride(s3.getEndpoint())
                .region(Region.of(s3.getRegion()))
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(s3.getAccessKey(), s3.getSecretKey())))
                .build()) {
            admin.createBucket(b -> b.bucket(BUCKET));
        }
        String p = "operaton.extensions.plugin.history-archive-s3.";
        registry.add(p + "endpoint", () -> s3.getEndpoint().toString());
        registry.add(p + "region", s3::getRegion);
        registry.add(p + "access-key", s3::getAccessKey);
        registry.add(p + "secret-key", s3::getSecretKey);
        registry.add(p + "sweep-interval", () -> "PT1S");
        registry.add(p + "sweep-min-age", () -> "PT0S");
    }

    @LocalServerPort
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    HistoryArchive archive;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    private HttpResponse<String> getHistory(String processInstanceId) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(
                                "http://localhost:" + port + "/api/claims/" + processInstanceId + "/history"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aSettledClaimIsArchivedThenRemovedFromTheEngineAndStillReadable() throws Exception {
        ProcessInstance claim = runtimeService.startProcessInstanceByKey(
                "claim-settlement", Map.of("claimant", "Erika Mustermann", "amount", 25_000_00L));
        String id = claim.getId();

        Task review = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(review.getName()).isEqualTo("Review claim");
        taskService.setAssignee(review.getId(), "alice");
        taskService.complete(review.getId());
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isZero();

        // the job executor runs the sweep, the batch seed job and the archive job: nobody calls the plugin
        Awaitility.await().atMost(Duration.ofSeconds(90)).until(() -> archive.isArchived(id));

        // the time to live of the claim's history ends (removal time in the past), and the cleanup runs
        historyService
                .setRemovalTimeToHistoricProcessInstances()
                .absoluteRemovalTime(new Date(System.currentTimeMillis() - 24L * 3600 * 1000))
                .byIds(id)
                .executeAsync();
        Awaitility.await()
                .atMost(Duration.ofSeconds(90))
                .until(() -> historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getRemovalTime()
                        .before(new Date()));
        historyService.cleanUpHistoryAsync(true);
        Awaitility.await()
                .atMost(Duration.ofSeconds(90))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(id)
                                .count()
                        == 0);

        // the engine has forgotten the claim; the service desk still has all of it
        HttpResponse<String> response = getHistory(id);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode doc = json.readTree(response.body());
        assertThat(doc.at("/processInstance/id").asText()).isEqualTo(id);
        assertThat(doc.at("/processInstance/state").asText()).isEqualTo("COMPLETED");
        assertThat(doc.get("activityInstances"))
                .extracting(activity -> activity.get("activityId").asText())
                .containsExactly(
                        "claim-reported",
                        "assess-claim",
                        "above-limit",
                        "review-claim",
                        "pay-out-claim",
                        "claim-settled");
        assertThat(doc.get("taskInstances")).singleElement().satisfies(task -> {
            assertThat(task.get("name").asText()).isEqualTo("Review claim");
            assertThat(task.get("assignee").asText()).isEqualTo("alice");
        });
        JsonNode variables = doc.get("variableInstances");
        assertThat(variable(variables, "claimant")).isEqualTo("Erika Mustermann");
        assertThat(variable(variables, "amount")).isEqualTo("2500000");
        assertThat(variable(variables, "risk")).isEqualTo("high");
        assertThat(variable(variables, "paymentReference")).isEqualTo("PAY-" + id);
    }

    @Test
    void aSmallClaimSkipsTheReviewAndIsArchivedToo() throws Exception {
        ProcessInstance claim = runtimeService.startProcessInstanceByKey(
                "claim-settlement", Map.of("claimant", "Max Mustermann", "amount", 120_00L));
        String id = claim.getId();

        Awaitility.await().atMost(Duration.ofSeconds(90)).until(() -> archive.isArchived(id));

        JsonNode doc = json.readTree(getHistory(id).body());
        assertThat(doc.get("taskInstances")).isEmpty();
        assertThat(variable(doc.get("variableInstances"), "risk")).isEqualTo("low");
    }

    @Test
    void aClaimThatIsStillOpenHasNoArchiveAndAnUnknownOneNeither() throws Exception {
        String open = runtimeService
                .startProcessInstanceByKey("claim-settlement", Map.of("claimant", "Open Case", "amount", 90_000_00L))
                .getId();

        assertThat(getHistory(open).statusCode()).isEqualTo(404);
        assertThat(getHistory("no-such-claim").statusCode()).isEqualTo(404);
        assertThat(archive.isArchived(open)).isFalse();
    }

    private static String variable(JsonNode variables, String name) {
        for (JsonNode variable : variables) {
            if (name.equals(variable.get("name").asText())) {
                return variable.at("/typedValue/value").asText();
            }
        }
        throw new AssertionError("no variable " + name + " in " + variables);
    }
}
