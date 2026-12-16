/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.google.cloud.NoCredentials;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import java.io.IOException;
import java.net.ServerSocket;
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
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the document review process end to end against PostgreSQL and Google Cloud Storage (fake-gcs-server). */
@SpringBootTest
@Testcontainers
class DocumentReviewIT {

    static final String BUCKET = "documents";

    /**
     * fake-gcs-server serves signed URLs only for requests whose Host is its {@code -public-host}, so it is published
     * on a host port chosen before it starts, like the 4443 of compose.yaml.
     */
    static final int PORT = freePort();

    static final String AUTHORITY = DockerClientFactory.instance().dockerHostIpAddress() + ":" + PORT;

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            // the data directory in memory: the image declares it a volume, which would stay behind after the test
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> gcs = new GenericContainer<>("fsouza/fake-gcs-server:1.52.3")
            .withCommand(
                    "-scheme",
                    "http",
                    "-port",
                    "4443",
                    "-backend",
                    "memory",
                    "-public-host",
                    AUTHORITY,
                    "-external-url",
                    "http://" + AUTHORITY)
            .withExposedPorts(4443)
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindPort(PORT), new ExposedPort(4443))))
            .waitingFor(Wait.forLogMessage(".*server started at.*", 1));

    @DynamicPropertySource
    static void gcsProperties(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.gcs.stores.documents.endpoint", () -> "http://" + AUTHORITY);
        // the Docker host of the test run is not necessarily a loopback address
        registry.add("operaton.extensions.connector.gcs.stores.documents.allow-insecure-http", () -> "true");
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("no free port for the emulator", e);
        }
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

    static Storage admin;

    @BeforeAll
    static void connect() {
        admin = StorageOptions.newBuilder()
                .setProjectId("example")
                .setHost("http://" + AUTHORITY)
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
    }

    @Test
    void approvedDocumentIsReviewedThroughASignedLinkAndArchived() throws Exception {
        byte[] content = "Contract text".getBytes(StandardCharsets.UTF_8);
        String processInstanceId = service.submit("contract.txt", "text/plain", content, "alice");

        Task task = awaitReviewTask(processInstanceId);
        assertThat(task.getDescription()).startsWith("Review \"contract.txt\" (submitted by alice): http");
        String url = task.getDescription().substring(task.getDescription().indexOf("http"));

        // the reviewer opens the link: the document is served straight from Google Cloud Storage
        HttpResponse<byte[]> download = HttpClient.newHttpClient()
                .send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(content);
        assertThat(url).contains("X-Goog-Signature=").contains("response-content-disposition=");

        String documentKey = (String) runtimeService.getVariable(processInstanceId, "documentKey");
        assertThat(documentKey).startsWith("incoming/").endsWith("/contract.txt");
        assertThat(admin.get(BlobId.of(BUCKET, documentKey)).getMetadata()).containsEntry("submitter", "alice");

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
        assertThat(admin.readAllBytes(BlobId.of(BUCKET, archiveKey))).isEqualTo(content);
        assertThat(admin.get(BlobId.of(BUCKET, archiveKey)).getMetadata())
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
        assertThat(admin.get(BlobId.of(BUCKET, "incoming/no-document/missing.txt")))
                .isNull();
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
        return admin.list(BUCKET, Storage.BlobListOption.prefix(prefix))
                .streamAll()
                .map(Blob::getName)
                .toList();
    }
}
