/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorException;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.variable.Variables;

/** What may be uploaded: bytes, text, streams and file variables; never a file of the engine host. */
class AzureBlobContentTest {

    @Test
    void convertsTheSupportedTypes() {
        AzureBlobContent bytes = AzureBlobContent.of("op", new byte[] {1, 2});
        assertThat(bytes.bytes()).containsExactly(1, 2);
        assertThat(bytes.contentType()).isEqualTo("application/octet-stream");

        AzureBlobContent text = AzureBlobContent.of("op", "hällo");
        assertThat(text.bytes()).isEqualTo("hällo".getBytes(StandardCharsets.UTF_8));
        assertThat(text.contentType()).isEqualTo("text/plain; charset=utf-8");

        AzureBlobContent stream = AzureBlobContent.of("op", new ByteArrayInputStream(new byte[] {7}));
        assertThat(stream.bytes()).containsExactly(7);

        AzureBlobContent file = AzureBlobContent.of(
                "op",
                Variables.fileValue("a.pdf")
                        .file(new byte[] {9})
                        .mimeType("application/pdf")
                        .create());
        assertThat(file.bytes()).containsExactly(9);
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.fileName()).isEqualTo("a.pdf");

        AzureBlobContent untyped = AzureBlobContent.of(
                "op", Variables.fileValue("b.bin").file(new byte[] {3}).create());
        assertThat(untyped.contentType()).isEqualTo("application/octet-stream");
    }

    @Test
    void refusesFilesAndPathsOfTheEngineHostWithoutReadingThem(@TempDir Path dir) throws IOException {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "do not upload");
        for (Object hostFile : new Object[] {secret, secret.toFile(), new File("/does/not/exist")}) {
            assertThatThrownBy(() -> AzureBlobContent.of("azure-blob-put", hostFile))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("azure-blob-put")
                    .hasMessageContaining("must not be a File or Path")
                    .hasMessageContaining("never reads files of the engine host");
        }
    }

    @Test
    void refusesNullUnsupportedTypesAndBrokenStreams() {
        assertThatThrownBy(() -> AzureBlobContent.of("op", null)).hasMessageContaining("required but was null");
        assertThatThrownBy(() -> AzureBlobContent.of("op", 42))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("java.lang.Integer");
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk gone");
            }
        };
        assertThatThrownBy(() -> AzureBlobContent.of("op", broken))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("cannot read the content")
                .hasMessageContaining("disk gone")
                .hasCauseInstanceOf(IOException.class);
    }
}
