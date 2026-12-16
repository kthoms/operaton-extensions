/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.s3.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.s3.S3ConnectorException;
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
class S3ContentTest {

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
            assertThatThrownBy(() -> S3Content.of("s3-put", value))
                    .isInstanceOf(S3ConnectorException.class)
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
            assertThatThrownBy(() -> S3Action.PUT.run(
                            null, new S3Params("s3-put", Map.of("content", value, "path", "/x", "key", "x"))))
                    .isInstanceOf(S3ConnectorException.class)
                    .hasMessageContaining("refused");
        }
    }

    @Test
    void documentedTypesStillWork() throws Exception {
        assertThat(S3Content.of("s3-put", ABC).bytes()).isEqualTo(ABC);
        assertThat(S3Content.of("s3-put", "abc").bytes()).isEqualTo(ABC);
        assertThat(S3Content.of("s3-put", new ByteArrayInputStream(ABC)).bytes())
                .isEqualTo(ABC);
        assertThat(S3Content.of("s3-put", Variables.fileValue("a.txt").file(ABC).create())
                        .bytes())
                .isEqualTo(ABC);
    }

    @Test
    void otherTypesAreStillRejectedWithTheAcceptedList() {
        assertThatThrownBy(() -> S3Content.of("s3-put", 42))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("byte[], String, InputStream or file variable");
    }
}
