/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Path normalisation and the refusal of every path that could leave the share (SEC-5). */
class SmbPathsTest {

    @Test
    void normalisesSeparatorsLeadingSlashesAndDotSegments() {
        assertThat(SmbPaths.normalize("inbox/orders.csv")).isEqualTo("inbox/orders.csv");
        assertThat(SmbPaths.normalize("/inbox/orders.csv")).isEqualTo("inbox/orders.csv");
        assertThat(SmbPaths.normalize("\\inbox\\sub\\orders.csv")).isEqualTo("inbox/sub/orders.csv");
        assertThat(SmbPaths.normalize("/inbox//./sub/")).isEqualTo("inbox/sub");
        assertThat(SmbPaths.normalize("/")).isEmpty();
        assertThat(SmbPaths.normalize("\\")).isEmpty();
        assertThat(SmbPaths.normalize("Bestellung März (final) #1.csv")).isEqualTo("Bestellung März (final) #1.csv");
        assertThat(SmbPaths.normalize("a..b/c.d./..e")).isEqualTo("a..b/c.d./..e");
    }

    @Test
    void refusesEveryPathThatCouldLeaveTheShare() {
        List<String> hostile = List.of(
                "..",
                "../x",
                "a/../../x",
                "/a/../..",
                "..\\x",
                "a\\..\\..\\x",
                "a/..",
                "./../x",
                "...",
                ".. ",
                " ..",
                "a/.../b",
                "%2e%2e/x".replace("%2e", "."),
                "//server/share/x",
                "\\\\server\\share\\x",
                "C:\\Windows",
                "C:/Windows",
                "file.txt:stream",
                "file.txt::$DATA",
                "a/*",
                "a?.txt",
                "a|b",
                "a<b",
                "a\"b",
                "a\0b",
                "a\nb");
        for (String path : hostile) {
            assertThatThrownBy(() -> SmbPaths.normalize(path))
                    .as("path %s", path.replace("\0", "\\0").replace("\n", "\\n"))
                    .isInstanceOf(SmbConnectorException.class)
                    .hasMessageContaining("refused");
        }
    }

    @Test
    void refusesAnEmptyPath() {
        assertThatThrownBy(() -> SmbPaths.normalize(null)).hasMessageContaining("path is required");
        assertThatThrownBy(() -> SmbPaths.normalize("  ")).hasMessageContaining("path is required");
    }

    @Test
    void splitsAndJoinsNormalisedPaths() {
        assertThat(SmbPaths.parentOf("a/b/c.txt")).isEqualTo("a/b");
        assertThat(SmbPaths.parentOf("c.txt")).isEmpty();
        assertThat(SmbPaths.baseName("a/b/c.txt")).isEqualTo("c.txt");
        assertThat(SmbPaths.join("", "c.txt")).isEqualTo("c.txt");
        assertThat(SmbPaths.join("a/b", "c.txt")).isEqualTo("a/b/c.txt");
        assertThat(SmbPaths.toWire("a/b/c.txt")).isEqualTo("a\\b\\c.txt");
    }
}
