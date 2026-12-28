/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WorkspacePathsTest {

    @TempDir
    Path tmp;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "../outside",
                "a/../../outside",
                "a/./b",
                "/etc/passwd",
                "a//b",
                "a/",
                "a\\b",
                ".git/config",
                "sub/.git/hooks/post-commit",
                ".GIT/config",
                "git~1/config",
                ".git./config",
                ".git /config",
                ".GIT../x",
                "a\u0000b",
                "a\nb",
                " "
            })
    void refusesPathsThatLeaveOrTouchTheRepository(String path) {
        assertThatThrownBy(() -> WorkspacePaths.check("path", path))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("parameter 'path'")
                .satisfies(
                        e -> assertThat(e.getMessage()).doesNotContain("passwd").doesNotContain("outside"));
    }

    @Test
    void acceptsOrdinaryPaths() {
        assertThat(WorkspacePaths.check("path", "deploy/values.yaml")).isEqualTo("deploy/values.yaml");
        assertThat(WorkspacePaths.check("path", ".github/workflows/ci.yml")).isEqualTo(".github/workflows/ci.yml");
        assertThat(WorkspacePaths.check("path", "gitignore")).isEqualTo("gitignore");
    }

    @Test
    void theLengthIsBounded() {
        String cap = "a".repeat(WorkspacePaths.MAX_PATH_LENGTH);
        assertThat(WorkspacePaths.check("path", cap)).hasSize(WorkspacePaths.MAX_PATH_LENGTH);
        assertThatThrownBy(() -> WorkspacePaths.check("path", cap + "a")).isInstanceOf(GitConnectorException.class);
    }

    @Test
    void aSymbolicLinkToTheOutsideIsRefusedForReadAndWrite() throws IOException {
        Path outside = Files.createDirectory(tmp.resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "do not read");
        Path work = Files.createDirectory(tmp.resolve("work")).toRealPath();
        Files.createSymbolicLink(work.resolve("link"), outside);
        Files.createSymbolicLink(work.resolve("file-link"), outside.resolve("secret.txt"));

        assertThatThrownBy(() -> WorkspacePaths.resolve(work, "path", "link/secret.txt", false))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("symbolic link");
        assertThatThrownBy(() -> WorkspacePaths.resolve(work, "path", "link/new.txt", true))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("symbolic link");
        assertThatThrownBy(() -> WorkspacePaths.resolve(work, "path", "file-link", false))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("symbolic link");
        assertThat(outside.resolve("new.txt")).doesNotExist();
    }

    @Test
    void parentDirectoriesAreCreatedOnlyForAWrite() throws IOException {
        Path work = Files.createDirectory(tmp.resolve("work")).toRealPath();
        Path target = WorkspacePaths.resolve(work, "path", "a/b/c.txt", false);
        assertThat(target).isEqualTo(work.resolve("a/b/c.txt"));
        assertThat(work.resolve("a")).doesNotExist();
        WorkspacePaths.resolve(work, "path", "a/b/c.txt", true);
        assertThat(work.resolve("a/b")).isDirectory();
    }

    @Test
    void aFileWhereADirectoryIsNeededIsRefused() throws IOException {
        Path work = Files.createDirectory(tmp.resolve("work")).toRealPath();
        Files.writeString(work.resolve("a"), "x");
        assertThatThrownBy(() -> WorkspacePaths.resolve(work, "path", "a/b.txt", true))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("directory");
    }
}
