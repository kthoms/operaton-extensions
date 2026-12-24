/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class WebdavPathsTest {

    @ParameterizedTest
    @CsvSource({"a/b.txt, /a/b.txt", "/a/b.txt, /a/b.txt", "/a/dir/, /a/dir/", "/, /", "x, /x"})
    void normalizesToALeadingSlash(String given, String expected) {
        assertThat(WebdavPaths.normalize("op", "path", given)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/a/../b", "/a/./b", "/..", "/a//b", "//a", "/a\\b", "/a\u0000b", "/a\nb"})
    void refusesTraversalEmptySegmentsAndControlCharactersWithoutEchoingThePath(String path) {
        assertThatThrownBy(() -> WebdavPaths.normalize("webdav-put", "path", path))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("webdav-put: parameter 'path'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("/a").doesNotContain("\\"));
    }

    @Test
    void thePathLengthLimitIsInclusive() {
        String atLimit = "/" + "a".repeat(WebdavPaths.MAX_PATH_LENGTH - 1);

        assertThat(WebdavPaths.normalize("op", "path", atLimit)).hasSize(WebdavPaths.MAX_PATH_LENGTH);
        assertThatThrownBy(() -> WebdavPaths.normalize("op", "path", atLimit + "a"))
                .hasMessageContaining("longer than 2048 characters");
    }

    @Test
    void blankIsRequiredNotEmpty() {
        assertThatThrownBy(() -> WebdavPaths.normalize("op", "path", "  "))
                .hasMessageContaining("parameter 'path' is required");
        assertThatThrownBy(() -> WebdavPaths.normalize("op", "path", null))
                .hasMessageContaining("parameter 'path' is required");
    }

    @Test
    void encodesSegmentWiseAndKeepsOnlyUnreservedCharacters() {
        assertThat(WebdavPaths.encode("/a b/Müller 100%/x?y#z.txt"))
                .isEqualTo("a%20b/M%C3%BCller%20100%25/x%3Fy%23z.txt");
        assertThat(WebdavPaths.encode("/")).isEmpty();
        assertThat(WebdavPaths.encode("/dir/")).isEqualTo("dir/");
        assertThat(WebdavPaths.encode("/A-z_0.9~")).isEqualTo("A-z_0.9~");
    }

    @Test
    void helpersSplitAndJoin() {
        assertThat(WebdavPaths.parent("/a/b/c.txt")).isEqualTo("/a/b");
        assertThat(WebdavPaths.parent("/c.txt")).isEqualTo("/");
        assertThat(WebdavPaths.parent("/")).isEqualTo("/");
        assertThat(WebdavPaths.name("/a/b/")).isEqualTo("b");
        assertThat(WebdavPaths.name("/")).isEmpty();
        assertThat(WebdavPaths.segments("/a/b/")).containsExactly("a", "b");
        assertThat(WebdavPaths.segments("/")).isEmpty();
        assertThat(WebdavPaths.join("/a", "b")).isEqualTo("/a/b");
        assertThat(WebdavPaths.join("/", "b")).isEqualTo("/b");
        assertThat(WebdavPaths.withoutTrailingSlash("/a/")).isEqualTo("/a");
        assertThat(WebdavPaths.withoutTrailingSlash("/")).isEqualTo("/");
    }
}
