/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The entry path rules, for every refused shape and the accepted normalizations. */
class EntryPathsTest {

    @ParameterizedTest
    @CsvSource({
        "a.txt, a.txt",
        "docs/a.txt, docs/a.txt",
        "./docs/a.txt, docs/a.txt",
        "docs//a.txt, docs/a.txt",
        "docs/./a.txt, docs/a.txt",
        "docs/a.txt/, docs/a.txt",
        "..a/b.., ..a/b..",
        "Grüße/Übersicht.pdf, Grüße/Übersicht.pdf"
    })
    void acceptedPathsAreNormalized(String raw, String expected) {
        assertThat(EntryPaths.normalize(raw, "Entry 1", false)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "../evil.txt|has a path with a '..' segment: parent-directory segments are refused (zip slip)",
                "docs/../../evil.txt|has a path with a '..' segment",
                "docs/..|has a path with a '..' segment",
                "/etc/passwd|has an absolute path: absolute paths are refused (zip slip)",
                "C:/Windows/evil.dll|has a path with a drive letter: drive paths are refused (zip slip)",
                "c:evil.dll|has a path with a drive letter",
                "docs\\..\\evil.txt|has a backslash in its name",
                "./|has no name",
            })
    void refusedPathsNameTheEntryAndTheRuleButNotTheName(String raw, String message) {
        assertThatThrownBy(() -> EntryPaths.normalize(raw, "Entry 7", false))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessageStartingWith("Entry 7 " + message)
                .hasMessageNotContaining("evil")
                .hasMessageNotContaining("passwd");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\u0000b", "a\nb", "a\u007fb", "a\u0085b"})
    void controlCharactersAreRefused(String raw) {
        assertThatThrownBy(() -> EntryPaths.normalize(raw, "Entry 2", false))
                .hasMessage("Entry 2 has a control character in its name");
    }

    @ParameterizedTest
    @ValueSource(ints = {EntryPaths.MAX_NAME_LENGTH - 1, EntryPaths.MAX_NAME_LENGTH})
    void namesUpToTheLimitAreAccepted(int length) {
        assertThat(EntryPaths.normalize("a".repeat(length), "Entry 1", false)).hasSize(length);
    }

    @org.junit.jupiter.api.Test
    void aNameOverTheLimitIsRefused() {
        assertThatThrownBy(() -> EntryPaths.normalize("a".repeat(EntryPaths.MAX_NAME_LENGTH + 1), "Entry 1", false))
                .hasMessage("Entry 1 has a name longer than 1024 characters");
    }

    @org.junit.jupiter.api.Test
    void emptyNamesAreRefusedAndTheRootDirectoryIsEmpty() {
        assertThatThrownBy(() -> EntryPaths.normalize("", "Entry 1", false)).hasMessage("Entry 1 has no name");
        assertThatThrownBy(() -> EntryPaths.normalize(null, "Entry 1", true)).hasMessage("Entry 1 has no name");
        assertThat(EntryPaths.normalize("./", "Entry 1", true)).isEmpty();
    }

    @org.junit.jupiter.api.Test
    void aRepeatedFilePathIsRefusedARepeatedDirectoryIsNot() {
        EntryPaths paths = new EntryPaths();
        assertThat(paths.check("docs/", "Entry 1", true)).isEqualTo("docs");
        assertThat(paths.check("./docs/", "Entry 2", true)).isEqualTo("docs");
        assertThat(paths.check("docs/a.txt", "Entry 3", false)).isEqualTo("docs/a.txt");
        assertThatThrownBy(() -> paths.check("./docs//a.txt", "Entry 4", false))
                .hasMessage("Entry 4 has the same path as an earlier entry: duplicate paths are refused");
        assertThatThrownBy(() -> paths.check("docs", "Entry 5", false))
                .hasMessage("Entry 5 has the same path as an earlier entry: duplicate paths are refused");
        assertThatThrownBy(() -> paths.check("docs/a.txt/", "Entry 6", true))
                .hasMessage("Entry 6 has the same path as an earlier entry: duplicate paths are refused");
    }
}
