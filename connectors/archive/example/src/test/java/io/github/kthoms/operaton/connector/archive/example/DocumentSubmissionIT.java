/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The document submission process end to end against PostgreSQL: list, check, extract, review, bundle. */
@SpringBootTest
@Testcontainers
class DocumentSubmissionIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private static byte[] zip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static Map<String, String> unzip(InputStream in) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private String submit(String applicationId, byte[] archive) {
        return runtimeService
                .startProcessInstanceByKey(
                        "document-submission",
                        Variables.putValue("applicationId", applicationId)
                                .putValue(
                                        "submission",
                                        Variables.fileValue(applicationId + ".zip")
                                                .file(archive)
                                                .mimeType("application/zip")
                                                .create()))
                .getId();
    }

    @Test
    void aCompleteSubmissionIsExtractedReviewedAndAnsweredWithABundle() throws IOException {
        Map<String, String> documents = new LinkedHashMap<>();
        documents.put("application-form.pdf", "%PDF application form");
        documents.put("id-document.pdf", "%PDF passport copy");
        documents.put("attachments/cv.txt", "Curriculum vitae");
        String id = submit("APP-1001", zip(documents));

        Task review = await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceId(id)
                                .taskDefinitionKey("reviewSubmission")
                                .singleResult(),
                        task -> task != null);
        assertThat(runtimeService.getVariable(id, "submittedFiles")).isEqualTo(3);
        FileValue document1 = runtimeService.getVariableTyped(id, "document1");
        assertThat(document1.getFilename()).isEqualTo("application-form.pdf");
        assertThat(document1.getValue()).hasContent("%PDF application form");
        FileValue document3 = runtimeService.getVariableTyped(id, "document3");
        assertThat(document3.getFilename()).isEqualTo("attachments/cv.txt");
        assertThat(document3.getMimeType()).isEqualTo("text/plain");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) runtimeService.getVariable(id, "documents");
        assertThat(entries).extracting(e -> e.get("variable")).containsExactly("document1", "document2", "document3");

        taskService.complete(review.getId(), Variables.putValue("decision", "approved"));

        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .finished()
                        .singleResult()
                        .getEndActivityId())
                .isEqualTo("decisionBundled");
        FileValue bundle = (FileValue) historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(id)
                .variableName("decisionBundle")
                .singleResult()
                .getTypedValue();
        assertThat(bundle.getFilename()).isEqualTo("decision-bundle.zip");
        assertThat(bundle.getMimeType()).isEqualTo("application/zip");
        Map<String, String> bundled = unzip(bundle.getValue());
        assertThat(bundled)
                .containsExactly(
                        Map.entry("decision.txt", "Application APP-1001%nDecision: approved%n".formatted()),
                        Map.entry("submission/application-form.pdf", "%PDF application form"),
                        Map.entry("submission/id-document.pdf", "%PDF passport copy"),
                        Map.entry("submission/attachments/cv.txt", "Curriculum vitae"));
    }

    @Test
    void anIncompleteSubmissionEndsNamingTheMissingDocumentAndExtractsNothing() throws IOException {
        String id = submit("APP-1002", zip(Map.of("application-form.pdf", "%PDF application form")));

        await().atMost(Duration.ofSeconds(60))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(id)
                                .finished()
                                .count()
                        == 1);
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getEndActivityId())
                .isEqualTo("submissionIncomplete");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("missingDocuments")
                        .singleResult()
                        .getValue())
                .isEqualTo("id-document.pdf");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableNameLike("document%")
                        .count())
                .isZero();
    }

    @Test
    void aZipSlipUploadStopsAtAnIncidentThatNamesTheRuleNotThePath() throws IOException {
        Map<String, String> hostile = new LinkedHashMap<>();
        hostile.put("application-form.pdf", "%PDF application form");
        hostile.put("../../../etc/cron.d/payload", "* * * * * root sh");
        String id = submit("APP-1003", zip(hostile));

        Incident incident = await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .singleResult(),
                        found -> found != null);
        assertThat(incident.getActivityId()).isEqualTo("listSubmission");
        assertThat(incident.getIncidentMessage())
                .isEqualTo(
                        "Entry 2 (central directory) has a path with a '..' segment: parent-directory segments are refused (zip slip)")
                .doesNotContain("cron");
        assertThat(runtimeService.getVariable(id, "submissionEntries")).isNull();
    }
}
