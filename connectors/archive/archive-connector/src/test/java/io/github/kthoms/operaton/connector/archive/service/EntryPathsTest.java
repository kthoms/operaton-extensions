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
        "..a/b..c, ..a/b..c",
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
                "file.txt:stream|has a colon in its name: colons are refused",
                "CON|has a Windows device name (CON, NUL, COM1, ...) in its path: refused",
                "docs/nul.txt|has a Windows device name",
                "Com1|has a Windows device name",
                "lpt9.log|has a Windows device name",
                "COM\u00b9|has a Windows device name",
                "aux/readme|has a Windows device name",
                "docs./a.txt|has a path segment ending in a dot or a space",
                "'a.txt '|has a path segment ending in a dot or a space",
                "evil\u202Etxt.exe|has a bidirectional, zero-width or TAG format character in its name",
                "a\u200Bb|has a bidirectional, zero-width or TAG format character",
                "a\u2066b|has a bidirectional, zero-width or TAG format character",
                "\uFEFFa|has a bidirectional, zero-width or TAG format character",
                "\uDB40\uDC00a|has a bidirectional, zero-width or TAG format character",
                "a\uDB40\uDC01b|has a bidirectional, zero-width or TAG format character",
                "\uDB40\uDC20a|has a bidirectional, zero-width or TAG format character",
                "a\uDB40\uDC7F|has a bidirectional, zero-width or TAG format character",
            })
    void refusedPathsNameTheEntryAndTheRuleButNotTheName(String raw, String message) {
        assertThatThrownBy(() -> EntryPaths.normalize(raw, "Entry 7", false))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessageStartingWith("Entry 7 " + message)
                .hasMessageNotContaining("evil")
                .hasMessageNotContaining("passwd");
    }

    @ParameterizedTest
    @ValueSource(strings = {"console.txt", "comma/con1", "lpt", "auxiliary.md", "docs/null"})
    void namesThatOnlyResembleWindowsDeviceNamesAreAccepted(String raw) {
        assertThat(EntryPaths.normalize(raw, "Entry 1", false)).isEqualTo(raw);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\uD83D\uDE00b", "a\uDB3F\uDFFFb", "a\uDB40\uDC80b"})
    void supplementaryCharactersOutsideTheTagBlockAreAccepted(String raw) {
        // an emoji, U+DFFFF and U+E0080: the code points just outside the refused U+E0000-U+E007F
        assertThat(EntryPaths.normalize(raw, "Entry 1", false)).isEqualTo(raw);
    }

    @org.junit.jupiter.api.Test
    void pathsThatCollideIgnoringCaseOrUnicodeNormalizationAreRefused() {
        EntryPaths paths = new EntryPaths();
        paths.check("\u00dcbersicht.pdf", "Entry 1", false);
        assertThatThrownBy(() -> paths.check("U\u0308bersicht.pdf", "Entry 2", false))
                .hasMessage("Entry 2 has the same path as an earlier entry (compared ignoring case and Unicode"
                        + " normalization): duplicate paths are refused");
        assertThatThrownBy(() -> paths.check("\u00fcBERSICHT.PDF", "Entry 3", false))
                .hasMessageStartingWith("Entry 3 has the same path as an earlier entry");
    }

    @org.junit.jupiter.api.Test
    void aPathThatIsAFileAndAFolderIsRefused() {
        EntryPaths fileFirst = new EntryPaths();
        fileFirst.check("docs", "Entry 1", false);
        assertThatThrownBy(() -> fileFirst.check("Docs/a.txt", "Entry 2", false))
                .hasMessage("Entry 2 lies in a folder that an earlier entry is a file of: refused");

        EntryPaths folderFirst = new EntryPaths();
        folderFirst.check("docs/a.txt", "Entry 1", false);
        folderFirst.check("docs/", "Entry 2", true);
        assertThatThrownBy(() -> folderFirst.check("DOCS", "Entry 3", false))
                .hasMessageStartingWith("Entry 3 has the same path as an earlier entry");

        EntryPaths implied = new EntryPaths();
        implied.check("docs/sub/a.txt", "Entry 1", false);
        assertThatThrownBy(() -> implied.check("docs/sub", "Entry 2", false))
                .hasMessage("Entry 2 is a file at a path an earlier entry uses as a folder: refused");
        // a folder that the files already imply may still be listed
        assertThat(implied.check("docs/sub/", "Entry 3", true)).isEqualTo("docs/sub");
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
                .hasMessage("Entry 4 has the same path as an earlier entry (compared ignoring case and"
                        + " Unicode normalization): duplicate paths are refused");
        assertThatThrownBy(() -> paths.check("docs", "Entry 5", false))
                .hasMessage("Entry 5 has the same path as an earlier entry (compared ignoring case and"
                        + " Unicode normalization): duplicate paths are refused");
        assertThatThrownBy(() -> paths.check("docs/a.txt/", "Entry 6", true))
                .hasMessage("Entry 6 has the same path as an earlier entry (compared ignoring case and"
                        + " Unicode normalization): duplicate paths are refused");
    }

    @org.junit.jupiter.api.Test
    void pathsThatNtfsAndApfsFoldTogetherAreDuplicates() {
        EntryPaths sigma = new EntryPaths();
        sigma.check("\u03c2.txt", "Entry 1", false);
        assertThatThrownBy(() -> sigma.check("\u03c3.txt", "Entry 2", false)).hasMessageContaining("duplicate paths");
        EntryPaths longS = new EntryPaths();
        longS.check("\u017f.txt", "Entry 1", false);
        assertThatThrownBy(() -> longS.check("s.txt", "Entry 2", false)).hasMessageContaining("duplicate paths");
    }
}
