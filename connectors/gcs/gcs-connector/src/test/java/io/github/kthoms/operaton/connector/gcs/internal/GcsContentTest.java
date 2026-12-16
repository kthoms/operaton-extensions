/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcs.GcsConnectorException;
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
class GcsContentTest {

    @Test
    void convertsTheSupportedTypes() {
        GcsContent bytes = GcsContent.of("op", new byte[] {1, 2});
        assertThat(bytes.bytes()).containsExactly(1, 2);
        assertThat(bytes.contentType()).isEqualTo("application/octet-stream");

        GcsContent text = GcsContent.of("op", "hällo");
        assertThat(text.bytes()).isEqualTo("hällo".getBytes(StandardCharsets.UTF_8));
        assertThat(text.contentType()).isEqualTo("text/plain; charset=utf-8");

        GcsContent stream = GcsContent.of("op", new ByteArrayInputStream(new byte[] {7}));
        assertThat(stream.bytes()).containsExactly(7);

        GcsContent file = GcsContent.of(
                "op",
                Variables.fileValue("a.pdf")
                        .file(new byte[] {9})
                        .mimeType("application/pdf")
                        .create());
        assertThat(file.bytes()).containsExactly(9);
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.fileName()).isEqualTo("a.pdf");

        GcsContent untyped = GcsContent.of(
                "op", Variables.fileValue("b.bin").file(new byte[] {3}).create());
        assertThat(untyped.contentType()).isEqualTo("application/octet-stream");
    }

    @Test
    void refusesFilesAndPathsOfTheEngineHostWithoutReadingThem(@TempDir Path dir) throws IOException {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "do not upload");
        for (Object hostFile : new Object[] {secret, secret.toFile(), new File("/does/not/exist")}) {
            assertThatThrownBy(() -> GcsContent.of("gcs-put", hostFile))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("gcs-put")
                    .hasMessageContaining("must not be a File or Path")
                    .hasMessageContaining("never reads files of the engine host");
        }
    }

    @Test
    void refusesNullUnsupportedTypesAndBrokenStreams() {
        assertThatThrownBy(() -> GcsContent.of("op", null)).hasMessageContaining("required but was null");
        assertThatThrownBy(() -> GcsContent.of("op", 42))
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("java.lang.Integer");
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk gone");
            }
        };
        assertThatThrownBy(() -> GcsContent.of("op", broken))
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("cannot read the content")
                .hasMessageContaining("disk gone")
                .hasCauseInstanceOf(IOException.class);
    }
}
