/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import org.junit.jupiter.api.Test;

class NameFiltersTest {

    private static Entry file(String relativePath) {
        String name = relativePath.substring(relativePath.lastIndexOf('/') + 1);
        return new Entry(name, "/in/" + relativePath, relativePath, EntryType.FILE, 1L, null, null, null);
    }

    @Test
    void noFilterMatchesEverything() {
        assertThat(NameFilters.of(null, null).test(file("a.txt"))).isTrue();
        assertThat(NameFilters.of(" ", "").test(file("a.txt"))).isTrue();
    }

    @Test
    void aGlobWithoutSlashMatchesTheNameAndWithSlashTheRelativePath() {
        assertThat(NameFilters.of("*.csv", null).test(file("a.csv"))).isTrue();
        assertThat(NameFilters.of("*.csv", null).test(file("sub/a.csv"))).isTrue();
        assertThat(NameFilters.of("*/*.csv", null).test(file("sub/a.csv"))).isTrue();
        assertThat(NameFilters.of("*/*.csv", null).test(file("a.csv"))).isFalse();
        assertThat(NameFilters.of("**/*.csv", null).test(file("a/b/c.csv"))).isTrue();
        assertThat(NameFilters.of("order-?.{csv,xml}", null).test(file("order-1.xml")))
                .isTrue();
        assertThat(NameFilters.of("order-?.{csv,xml}", null).test(file("order-1.txt")))
                .isFalse();
        assertThat(NameFilters.of("[!a]*.txt", null).test(file("b.txt"))).isTrue();
        assertThat(NameFilters.of("[!a]*.txt", null).test(file("a.txt"))).isFalse();
    }

    @Test
    void aRegexMustMatchTheWholeNameAndBothMustMatchWhenBothAreGiven() {
        assertThat(NameFilters.of(null, "scan-\\d+\\.pdf").test(file("scan-12.pdf")))
                .isTrue();
        assertThat(NameFilters.of(null, "scan-\\d+").test(file("scan-12.pdf"))).isFalse();
        assertThat(NameFilters.of("*.pdf", "scan-.*").test(file("scan-1.pdf"))).isTrue();
        assertThat(NameFilters.of("*.pdf", "scan-.*").test(file("other.pdf"))).isFalse();
    }

    @Test
    void invalidPatternsFailNamingTheParameterNeverThePattern() {
        assertThatThrownBy(() -> NameFilters.of("a{b", null))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessage("'glob' has an unclosed '{'");
        assertThatThrownBy(() -> NameFilters.of("a}", null)).hasMessage("'glob' has an unbalanced '}'");
        assertThatThrownBy(() -> NameFilters.of("[abc", null)).hasMessage("'glob' has an unclosed '['");
        assertThatThrownBy(() -> NameFilters.of("abc\\", null)).hasMessage("'glob' ends with a lone backslash");
        assertThatThrownBy(() -> NameFilters.of(null, "(SECRET-PATTERN"))
                .hasMessage("'regex' is not a valid regular expression");
    }

    @Test
    void thePatternLengthLimitIsInclusive() {
        String atLimit = "a".repeat(NameFilters.MAX_PATTERN_LENGTH);

        assertThat(NameFilters.of(null, atLimit).test(file(atLimit))).isTrue();
        assertThatThrownBy(() -> NameFilters.of(null, atLimit + "a"))
                .hasMessage("'regex' is longer than 512 characters");
    }
}
