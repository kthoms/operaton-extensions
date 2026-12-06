/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.variable.Variables;

/** A File or Path content value must never make the connector read the engine host's disk. */
class SftpContentTest {

    private static final byte[] ABC = "abc".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dir;

    private List<Object> hostFileValues() throws Exception {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "top secret");
        return List.of(secret, secret.toFile(), new File("/etc/passwd"), Path.of("/etc/passwd"));
    }

    @Test
    void filesAndPathsAreRefusedWithoutEchoingThePath() throws Exception {
        for (Object value : hostFileValues()) {
            assertThatThrownBy(() -> SftpContent.of("sftp-put", value))
                    .isInstanceOf(SftpConnectorException.class)
                    .hasMessageContaining("'content'")
                    .hasMessageContaining("byte[], String, InputStream or file variable")
                    .hasMessageContaining("refused")
                    .hasMessageNotContaining("secret")
                    .hasMessageNotContaining("passwd");
        }
    }

    @Test
    void putIsRefusedBeforeTheServerIsTouched() throws Exception {
        for (Object value : hostFileValues()) {
            // a null store/session would throw a NullPointerException if the action got that far
            assertThatThrownBy(() -> SftpAction.PUT.run(
                            null, new SftpParams("sftp-put", Map.of("content", value, "path", "/x", "key", "x"))))
                    .isInstanceOf(SftpConnectorException.class)
                    .hasMessageContaining("refused");
        }
    }

    @Test
    void documentedTypesStillWork() throws Exception {
        assertThat(SftpContent.of("sftp-put", ABC).bytes()).isEqualTo(ABC);
        assertThat(SftpContent.of("sftp-put", "abc").bytes()).isEqualTo(ABC);
        assertThat(SftpContent.of("sftp-put", new ByteArrayInputStream(ABC)).bytes())
                .isEqualTo(ABC);
        assertThat(SftpContent.of(
                                "sftp-put",
                                Variables.fileValue("a.txt").file(ABC).create())
                        .bytes())
                .isEqualTo(ABC);
    }

    @Test
    void otherTypesAreStillRejectedWithTheAcceptedList() {
        assertThatThrownBy(() -> SftpContent.of("sftp-put", 42))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("byte[], String, InputStream or file variable");
    }
}
