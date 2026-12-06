/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.storage.blob.models.BlobStorageException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The connectors run from BPMN in an embedded engine against Azurite. */
class AzureBlobConnectorEngineTest extends AbstractAzureBlobEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy(
                "azure-blob-roundtrip",
                "azure-blob-get-missing",
                "azure-blob-get-limited",
                "azure-blob-other-store",
                "azure-blob-unknown-store",
                "azure-blob-put-without-key");
    }

    @Test
    void putSasGetListMoveAndDeleteFromAFileVariable() throws Exception {
        String text = "Quarterly report";
        FileValue file = Variables.fileValue("report.txt")
                .file(text.getBytes(StandardCharsets.UTF_8))
                .mimeType("text/plain")
                .create();

        ProcessInstance instance = start(
                "azure-blob-roundtrip",
                Map.of(
                        "document", file,
                        "documentName", "report.txt",
                        "objectKey", "reports/2026/report.txt",
                        "contentType", "text/plain",
                        "owner", "alice",
                        "prefix", "reports/"));

        assertThat(historic(instance, "putKey")).isEqualTo("reports/2026/report.txt");
        assertThat((String) historic(instance, "putEtag")).isNotBlank();
        assertThat(historic(instance, "putVersionId")).isNull();
        assertThat(historic(instance, "text")).isEqualTo(text);
        assertThat(historic(instance, "getContentType")).isEqualTo("text/plain");
        assertThat(historic(instance, "getLength")).isEqualTo((long) text.length());
        assertThat((String) historic(instance, "metadataJson")).isEqualTo("{\"owner\":\"alice\"}");

        FileValue downloaded = (FileValue) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("downloaded")
                .singleResult()
                .getTypedValue();
        assertThat(downloaded.getFilename()).isEqualTo("report.txt");
        assertThat(downloaded.getMimeType()).isEqualTo("text/plain");
        try (InputStream content = downloaded.getValue()) {
            assertThat(new String(content.readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo(text);
        }

        assertThat((String) historic(instance, "keysJson")).contains("\"reports/2026/report.txt\"");
        assertThat(historic(instance, "count")).isEqualTo(1);
        assertThat(historic(instance, "truncated")).isEqualTo(false);
        assertThat((String) historic(instance, "url")).contains("reports/2026/report.txt");
        assertThat(Instant.parse((String) historic(instance, "expiresAt"))).isAfter(Instant.now());

        // the process moved the object to archive/ and deleted it again
        assertThat(historic(instance, "moved")).isEqualTo(true);
        assertThat(historic(instance, "archivedKey")).isEqualTo("archive/report.txt");
        assertThat(historic(instance, "deletedKey")).isEqualTo("archive/report.txt");
        assertThatThrownBy(() -> getBlob(CONTAINER, "reports/2026/report.txt"))
                .isInstanceOf(BlobStorageException.class);
        assertThatThrownBy(() -> getBlob(CONTAINER, "archive/report.txt")).isInstanceOf(BlobStorageException.class);
    }

    @Test
    void sasUrlOfTheProcessDownloadsTheBlobWhileItExists() throws Exception {
        ProcessInstance instance = start(
                "azure-blob-roundtrip",
                Map.of(
                        "document",
                        new ByteArrayInputStream("streamed".getBytes(StandardCharsets.UTF_8)),
                        "documentName",
                        "streamed.txt",
                        "objectKey",
                        "link/streamed.txt",
                        "contentType",
                        "text/plain",
                        "owner",
                        "bob",
                        "prefix",
                        "link/"));
        // the object is gone at the end (moved and deleted); put it back and use the URL of the run
        putBlob(CONTAINER, "link/streamed.txt", "streamed".getBytes(StandardCharsets.UTF_8));

        assertThat(download((String) historic(instance, "url"))).isEqualTo("streamed".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aCallCanRaiseTheSizeLimit() {
        putBlob(CONTAINER, "limits/big.bin", "a".repeat(3000).getBytes(StandardCharsets.UTF_8));

        ProcessInstance instance =
                start("azure-blob-get-limited", Map.of("objectKey", "limits/big.bin", "maxSize", 5000L));

        assertThat((String) historic(instance, "text")).hasSize(3000);
    }

    @Test
    void getAboveTheDefaultLimitIsRefused() {
        putBlob(CONTAINER, "limits/over.bin", new byte[2048]);

        assertThatThrownBy(
                        () -> start("azure-blob-get-limited", Map.of("objectKey", "limits/over.bin", "maxSize", 1024)))
                .hasStackTraceContaining(AzureBlobTooLargeException.class.getName())
                .hasStackTraceContaining("above the download limit of 1024 bytes");
    }

    @Test
    void getOfAMissingObjectFailsTheProcessWithTheNotFoundException() {
        assertThatThrownBy(() -> start("azure-blob-get-missing", Map.of()))
                .isInstanceOf(AzureBlobNotFoundException.class)
                .hasStackTraceContaining(AzureBlobNotFoundException.class.getName())
                .hasStackTraceContaining("missing/object.txt");
    }

    @Test
    void aCallCanSelectAnotherStore() {
        ProcessInstance instance = start(
                "azure-blob-other-store", Map.of("document", "to the other container", "objectKey", "other/doc.txt"));

        assertThat(historic(instance, "container")).isEqualTo(OTHER_CONTAINER);
        assertThat(getBlob(OTHER_CONTAINER, "other/doc.txt"))
                .isEqualTo("to the other container".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void anUnknownStoreAndAMissingKeyFailLoudly() {
        assertThatThrownBy(() -> start("azure-blob-unknown-store", Map.of()))
                .hasStackTraceContaining("Unknown Azure Blob store 'nope'")
                .hasStackTraceContaining("docs");
        assertThatThrownBy(() -> start("azure-blob-put-without-key", Map.of()))
                .hasStackTraceContaining("azure-blob-put: parameter 'key' is required");
    }

    @Test
    void failedStartsLeaveNoProcessInstanceBehind() {
        assertThatThrownBy(() -> start("azure-blob-get-missing", Map.of()))
                .isInstanceOf(AzureBlobNotFoundException.class);
        assertThatThrownBy(() -> start("azure-blob-put-without-key", Map.of()))
                .isInstanceOf(AzureBlobConnectorException.class);
        assertThatThrownBy(() -> start("azure-blob-unknown-store", Map.of()))
                .isInstanceOf(AzureBlobConnectorException.class);
        for (String key :
                new String[] {"azure-blob-get-missing", "azure-blob-put-without-key", "azure-blob-unknown-store"}) {
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey(key)
                            .count())
                    .as(key)
                    .isZero();
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processDefinitionKey(key)
                            .count())
                    .as(key)
                    .isZero();
        }
    }
}
