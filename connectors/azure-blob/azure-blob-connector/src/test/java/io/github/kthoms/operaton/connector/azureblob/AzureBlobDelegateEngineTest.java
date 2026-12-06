/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.storage.blob.models.BlobStorageException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The JavaDelegate alternatives, instantiated by class name as in a plain engine. */
class AzureBlobDelegateEngineTest extends AbstractAzureBlobEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy(
                "azure-blob-delegates",
                "azure-blob-delegate-unknown-store",
                "azure-blob-delegate-too-large",
                "azure-blob-delegate-not-found");
    }

    @Test
    void delegatesCoverTheSameOperationsAndKeepTheFileVariableMetadata() throws Exception {
        FileValue file = Variables.fileValue("contract.pdf")
                .file("%PDF-contract".getBytes(StandardCharsets.UTF_8))
                .mimeType("application/pdf")
                .create();

        ProcessInstance instance = start(
                "azure-blob-delegates",
                Map.of(
                        "document", file,
                        "documentName", "contract.pdf",
                        "objectKey", "delegates/contract.pdf",
                        "contentType", "application/pdf",
                        "owner", "carol",
                        "prefix", "delegates/"));

        assertThat((String) historic(instance, "azureBlobEtag")).isNotBlank();
        assertThat(historic(instance, "azureBlobKey")).isEqualTo("delegates/contract.pdf");
        assertThat((String) historic(instance, "linkUrl")).contains("delegates/contract.pdf");
        assertThat(historic(instance, "azureBlobCount")).isEqualTo(1);
        assertThat((String) historic(instance, "azureBlobKeysJson")).isEqualTo("[\"delegates/contract.pdf\"]");
        assertThat(historic(instance, "azureBlobContentType")).isEqualTo("application/pdf");
        assertThat(historic(instance, "copyMoved")).isEqualTo(true);
        assertThat(historic(instance, "copyKey")).isEqualTo("archive/contract.pdf");
        assertThat(historic(instance, "delKey")).isEqualTo("archive/contract.pdf");

        FileValue downloaded = (FileValue) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("downloaded")
                .singleResult()
                .getTypedValue();
        assertThat(downloaded.getFilename()).isEqualTo("contract.pdf");
        assertThat(downloaded.getMimeType()).isEqualTo("application/pdf");
        try (InputStream content = downloaded.getValue()) {
            assertThat(new String(content.readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo("%PDF-contract");
        }
        assertThatThrownBy(() -> getBlob(CONTAINER, "archive/contract.pdf")).isInstanceOf(BlobStorageException.class);
    }

    @Test
    void aMissingContentVariableFailsLoudly() {
        assertThatThrownBy(() -> start(
                        "azure-blob-delegates",
                        Map.of(
                                "documentName", "x",
                                "objectKey", "delegates/none",
                                "contentType", "text/plain",
                                "owner", "x",
                                "prefix", "delegates/")))
                .hasStackTraceContaining("the content variable 'document' does not exist");
    }

    @Test
    void delegatesFailLoudlyForAnUnknownStoreAndLeaveNoProcessInstance() {
        assertThatThrownBy(() -> start("azure-blob-delegate-unknown-store", Map.of()))
                .hasStackTraceContaining("Unknown Azure Blob store 'nope'")
                .hasStackTraceContaining("docs");
        assertNothingRunningAndNothingReached("azure-blob-delegate-unknown-store");
    }

    @Test
    void delegatesRefuseBlobsAboveTheSizeLimit() {
        putBlob(CONTAINER, "delegates/big.bin", new byte[100]);

        assertThatThrownBy(() -> start("azure-blob-delegate-too-large", Map.of("objectKey", "delegates/big.bin")))
                .isInstanceOf(AzureBlobTooLargeException.class)
                .hasMessageContaining("above the download limit of 10 bytes");
        assertNothingRunningAndNothingReached("azure-blob-delegate-too-large");
    }

    @Test
    void delegatesReportAMissingBlobAsNotFound() {
        assertThatThrownBy(() -> start("azure-blob-delegate-not-found", Map.of()))
                .isInstanceOf(AzureBlobNotFoundException.class)
                .hasMessageContaining("missing/delegate.txt");
        assertNothingRunningAndNothingReached("azure-blob-delegate-not-found");
    }

    private static void assertNothingRunningAndNothingReached(String processKey) {
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey(processKey)
                        .count())
                .as("the failed start rolled back")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey(processKey)
                        .count())
                .isZero();
    }
}
