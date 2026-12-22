/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.storage.StorageException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The JavaDelegate alternatives, instantiated by class name as in a plain engine. */
class GcsDelegateEngineTest extends AbstractGcsEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("gcs-delegates", "gcs-delegate-unknown-store", "gcs-delegate-too-large", "gcs-delegate-not-found");
    }

    @Test
    void delegatesCoverTheSameOperationsAndKeepTheFileVariableMetadata() throws Exception {
        FileValue file = Variables.fileValue("contract.pdf")
                .file("%PDF-contract".getBytes(StandardCharsets.UTF_8))
                .mimeType("application/pdf")
                .create();

        ProcessInstance instance = start(
                "gcs-delegates",
                Map.of(
                        "document", file,
                        "documentName", "contract.pdf",
                        "objectKey", "delegates/contract.pdf",
                        "contentType", "application/pdf",
                        "owner", "carol",
                        "prefix", "delegates/"));

        assertThat((String) historic(instance, "gcsEtag")).isNotBlank();
        assertThat(historic(instance, "gcsKey")).isEqualTo("delegates/contract.pdf");
        assertThat((String) historic(instance, "linkUrl")).contains("delegates/contract.pdf");
        assertThat(historic(instance, "gcsCount")).isEqualTo(1);
        assertThat((String) historic(instance, "gcsKeysJson")).isEqualTo("[\"delegates/contract.pdf\"]");
        assertThat(historic(instance, "gcsContentType")).isEqualTo("application/pdf");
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
        assertThatThrownBy(() -> getObject(BUCKET, "archive/contract.pdf")).isInstanceOf(StorageException.class);
    }

    @Test
    void aMissingContentVariableFailsLoudly() {
        assertThatThrownBy(() -> start(
                        "gcs-delegates",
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
        assertThatThrownBy(() -> start("gcs-delegate-unknown-store", Map.of()))
                .hasStackTraceContaining("Unknown Google Cloud Storage store 'nope'")
                .hasStackTraceContaining("docs");
        assertNothingRunningAndNothingReached("gcs-delegate-unknown-store");
    }

    @Test
    void delegatesRefuseObjectsAboveTheSizeLimit() {
        putObject(BUCKET, "delegates/big.bin", new byte[100]);

        assertThatThrownBy(() -> start("gcs-delegate-too-large", Map.of("objectKey", "delegates/big.bin")))
                .isInstanceOf(GcsTooLargeException.class)
                .hasMessageContaining("above the download limit of 10 bytes");
        assertNothingRunningAndNothingReached("gcs-delegate-too-large");
    }

    @Test
    void delegatesReportAMissingObjectAsNotFound() {
        assertThatThrownBy(() -> start("gcs-delegate-not-found", Map.of()))
                .isInstanceOf(GcsNotFoundException.class)
                .hasMessageContaining("missing/delegate.txt");
        assertNothingRunningAndNothingReached("gcs-delegate-not-found");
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
