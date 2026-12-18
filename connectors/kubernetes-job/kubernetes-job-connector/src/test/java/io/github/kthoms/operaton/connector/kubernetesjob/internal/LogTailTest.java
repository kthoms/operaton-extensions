/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class LogTailTest {

    private static String tail(String log, int chars) throws IOException {
        return LogTail.read(new ByteArrayInputStream(log.getBytes(StandardCharsets.UTF_8)), chars, 1 << 20, "test pod");
    }

    @Test
    void aShortLogIsReturnedWhole() throws IOException {
        assertThat(tail("one\ntwo\n", 100)).isEqualTo("one\ntwo\n");
        assertThat(tail("", 10)).isEmpty();
    }

    @Test
    void aLongLogIsCutToItsLastCharacters() throws IOException {
        assertThat(tail("0123456789", 10)).isEqualTo("0123456789");
        assertThat(tail("0123456789", 9)).isEqualTo("123456789");
        assertThat(tail("0123456789", 1)).isEqualTo("9");
        assertThat(tail("x".repeat(100_000) + "END", 3)).isEqualTo("END");
    }

    @Test
    void multiByteCharactersAreNeverSplit() throws IOException {
        String log = "ä".repeat(50) + "ö".repeat(5);

        assertThat(tail(log, 5)).isEqualTo("ööööö");
        assertThat(tail(log, 7)).isEqualTo("ääööööö");
        // a supplementary character takes two chars; a cut inside it drops the half
        String emoji = "ab" + "😀".repeat(4);
        assertThat(tail(emoji, 7)).isEqualTo("😀".repeat(3));
        assertThat(tail(emoji, 8)).isEqualTo("😀".repeat(4));
    }

    @Test
    void aLogOverTheReadCapFailsInsteadOfFillingTheHeap() throws IOException {
        byte[] log = new byte[101];
        assertThat(log).hasSize(101);
        assertThatThrownBy(() -> LogTail.read(new ByteArrayInputStream(log), 10, 100, "pod ns/p of Job j"))
                .isInstanceOf(KubernetesJobConnectorException.class)
                .hasMessage("The log of pod ns/p of Job j has more than 100 bytes within the requested lines");
        assertThat(LogTail.read(new ByteArrayInputStream(new byte[100]), 10, 100, "p"))
                .hasSize(10);
    }
}
