/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.blob.models.BlobItem;
import com.azure.storage.blob.models.ListBlobsOptions;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.azure.AzuriteContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the document review process end to end against PostgreSQL and Azure Blob Storage (Azurite). */
@SpringBootTest
@Testcontainers
class DocumentReviewIT {

    static final String CONTAINER = "documents";

    /** Azurite with the blob service only: the default command also starts queue and table. */
    static class BlobOnlyAzurite extends AzuriteContainer {
        BlobOnlyAzurite() {
            super("mcr.microsoft.com/azure-storage/azurite:3.38.0");
        }

        @Override
        protected void configure() {
            super.configure();
            setCommand("azurite-blob", "--blobHost", "0.0.0.0", "--location", "/data", "--skipApiVersionCheck");
            waitingFor(Wait.forLogMessage(".*Azurite Blob service successfully listens on.*", 1));
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static AzuriteContainer azurite = new BlobOnlyAzurite();

    @DynamicPropertySource
    static void azureProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.azure-blob.stores.documents.connection-string",
                azurite::getConnectionString);
        // the Docker host of the test run is not necessarily a loopback address
        registry.add("operaton.extensions.connector.azure-blob.stores.documents.allow-insecure-http", () -> "true");
    }

    @Autowired
    DocumentReviewService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    static BlobContainerClient admin;

    @BeforeAll
    static void connect() {
        admin = new BlobServiceClientBuilder()
                .connectionString(azurite.getConnectionString())
                .buildClient()
                .getBlobContainerClient(CONTAINER);
    }

    @Test
    void approvedDocumentIsReviewedThroughASasLinkAndArchived() throws Exception {
        byte[] content = "Contract text".getBytes(StandardCharsets.UTF_8);
        String processInstanceId = service.submit("contract.txt", "text/plain", content, "alice");

        Task task = awaitReviewTask(processInstanceId);
        assertThat(task.getDescription()).startsWith("Review \"contract.txt\" (submitted by alice): http");
        String url = task.getDescription().substring(task.getDescription().indexOf("http"));

        // the reviewer opens the link: the document is served straight from Azure Blob Storage
        HttpResponse<byte[]> download = HttpClient.newHttpClient()
                .send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(content);
        assertThat(download.headers().firstValue("Content-Disposition"))
                .hasValueSatisfying(v -> assertThat(v).contains("contract.txt"));

        String documentKey = (String) runtimeService.getVariable(processInstanceId, "documentKey");
        assertThat(documentKey).startsWith("incoming/").endsWith("/contract.txt");
        assertThat(admin.getBlobClient(documentKey).getProperties().getMetadata())
                .containsEntry("submitter", "alice");

        taskService.complete(task.getId(), Map.of("approved", true));

        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .activityId("archived")
                        .count())
                .isEqualTo(1);
        String archiveKey = documentKey.replace("incoming/", "archive/");
        assertThat(keys("archive/")).contains(archiveKey);
        assertThat(keys("incoming/")).doesNotContain(documentKey);
        assertThat(admin.getBlobClient(archiveKey).downloadContent().toBytes()).isEqualTo(content);
        assertThat(admin.getBlobClient(archiveKey).getProperties().getMetadata())
                .containsEntry("state", "approved")
                .containsEntry("submitter", "alice");
    }

    @Test
    void rejectedDocumentIsDeleted() {
        String processInstanceId =
                service.submit("draft.txt", "text/plain", "Draft".getBytes(StandardCharsets.UTF_8), "alice");

        Task task = awaitReviewTask(processInstanceId);
        String documentKey = (String) runtimeService.getVariable(processInstanceId, "documentKey");
        assertThat(keys("incoming/")).contains(documentKey);

        taskService.complete(task.getId(), Map.of("approved", false));

        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .activityId("rejected")
                        .count())
                .isEqualTo(1);
        assertThat(keys("incoming/")).doesNotContain(documentKey);
        assertThat(keys("archive/")).noneMatch(k -> k.endsWith("/draft.txt"));
    }

    @Test
    void aProcessWithoutDocumentFailsLoudlyWithAnIncident() {
        String processInstanceId = runtimeService
                .startProcessInstanceByKey(
                        DocumentReviewService.PROCESS_KEY,
                        Map.of(
                                "documentId", "no-document",
                                "documentName", "missing.txt",
                                "documentContentType", "text/plain",
                                "submitter", "alice"))
                .getId();

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(processInstanceId)
                                .count())
                        .isEqualTo(1));
        String incidentJob = runtimeService
                .createIncidentQuery()
                .processInstanceId(processInstanceId)
                .singleResult()
                .getConfiguration();
        assertThat(managementService.getJobExceptionStacktrace(incidentJob)).contains("document");
        assertThat(admin.getBlobClient("incoming/no-document/missing.txt").exists())
                .isFalse();
    }

    private Task awaitReviewTask(String processInstanceId) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> taskService
                                .createTaskQuery()
                                .processInstanceId(processInstanceId)
                                .count()
                        == 1);
        Task task = taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        assertThat(task.getName()).isEqualTo("Review document");
        return task;
    }

    private static List<String> keys(String prefix) {
        return admin.listBlobs(new ListBlobsOptions().setPrefix(prefix), null).stream()
                .map(BlobItem::getName)
                .toList();
    }
}
