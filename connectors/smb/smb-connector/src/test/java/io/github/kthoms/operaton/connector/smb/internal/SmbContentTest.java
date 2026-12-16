/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.smb.SmbConnectorException;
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
class SmbContentTest {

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
            assertThatThrownBy(() -> SmbContent.of("smb-put", value))
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("'content'")
                    .hasMessageContaining("byte[], String, InputStream or file variable")
                    .hasMessageContaining("refused")
                    .hasMessageNotContaining("secret")
                    .hasMessageNotContaining("passwd");
        }
    }

    @Test
    void putIsRefusedBeforeAnyConnection() throws Exception {
        for (Object value : hostFileValues()) {
            // a null registry would throw a NullPointerException if the action looked up a server (and so
            // connected) before checking the content
            assertThatThrownBy(() -> SmbAction.PUT.execute(null, Map.of("content", value, "path", "/x")))
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("refused");
        }
    }

    @Test
    void documentedTypesStillWork() throws Exception {
        assertThat(SmbContent.of("smb-put", ABC).bytes()).isEqualTo(ABC);
        assertThat(SmbContent.of("smb-put", "abc").bytes()).isEqualTo(ABC);
        assertThat(SmbContent.of("smb-put", new ByteArrayInputStream(ABC)).bytes())
                .isEqualTo(ABC);
        assertThat(SmbContent.of(
                                "smb-put",
                                Variables.fileValue("a.txt").file(ABC).create())
                        .bytes())
                .isEqualTo(ABC);
    }

    @Test
    void otherTypesAreStillRejectedWithTheAcceptedList() {
        assertThatThrownBy(() -> SmbContent.of("smb-put", 42))
                .isInstanceOf(SmbConnectorException.class)
                .hasMessageContaining("byte[], String, InputStream or file variable");
    }
}
