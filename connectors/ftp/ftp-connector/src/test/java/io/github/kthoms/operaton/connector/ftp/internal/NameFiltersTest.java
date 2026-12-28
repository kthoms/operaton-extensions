/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.FtpConnectorException;
import io.github.kthoms.operaton.connector.ftp.FtpResults.Entry;
import io.github.kthoms.operaton.connector.ftp.FtpResults.EntryType;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class NameFiltersTest {

    private static Entry entry(String relative) {
        return new Entry(
                relative.substring(relative.lastIndexOf('/') + 1),
                "/in/" + relative,
                relative,
                EntryType.FILE,
                1,
                null);
    }

    @Test
    void globMatchesTheNameOrTheRelativePath() {
        Predicate<Entry> csv = NameFilters.of("orders-*.csv", null);
        assertThat(csv.test(entry("orders-1.csv"))).isTrue();
        assertThat(csv.test(entry("orders-1.csv.part"))).isFalse();
        assertThat(csv.test(entry("sub/orders-1.csv"))).isTrue();
        Predicate<Entry> path = NameFilters.of("sub/*.{csv,txt}", null);
        assertThat(path.test(entry("sub/a.txt"))).isTrue();
        assertThat(path.test(entry("other/a.txt"))).isFalse();
        assertThat(path.test(entry("sub/deep/a.txt"))).isFalse();
        assertThat(NameFiltersHolder.of("**/a?.[0-9]").test(entry("x/y/ab.5"))).isTrue();
        assertThat(NameFiltersHolder.of("**/a?.[!0-9]").test(entry("x/y/ab.5"))).isFalse();
    }

    @Test
    void bracketSetsMatchLiterallyAndCannotChangeThePattern() {
        // '&&' is an intersection in a Java character class and a backslash an escape: in a glob they are characters
        Predicate<Entry> ampersands = NameFiltersHolder.of("a[x&&y]b");
        assertThat(ampersands.test(entry("a&b"))).isTrue();
        assertThat(ampersands.test(entry("axb"))).isTrue();
        assertThat(ampersands.test(entry("ayb"))).isTrue();
        assertThat(ampersands.test(entry("azb"))).isFalse();
        Predicate<Entry> backslash = NameFiltersHolder.of("a[\\d]b");
        assertThat(backslash.test(entry("a\\b"))).isTrue();
        assertThat(backslash.test(entry("a5b"))).as("not the class of digits").isFalse();
        Predicate<Entry> bracket = NameFiltersHolder.of("a[[]b");
        assertThat(bracket.test(entry("a[b"))).isTrue();
        Predicate<Entry> caret = NameFiltersHolder.of("a[^b]c");
        assertThat(caret.test(entry("a^c"))).isTrue();
        assertThat(caret.test(entry("abc")))
                .as("a caret is not a negation in a glob")
                .isTrue();
        assertThat(caret.test(entry("axc"))).isFalse();
        Predicate<Entry> dashes = NameFiltersHolder.of("[-a]x[b-]y");
        assertThat(dashes.test(entry("-x-y"))).isTrue();
        assertThat(dashes.test(entry("axby"))).isTrue();
        assertThat(dashes.test(entry("cxcy"))).isFalse();
        Predicate<Entry> negated = NameFiltersHolder.of("[!a-c]x");
        assertThat(negated.test(entry("dx"))).isTrue();
        assertThat(negated.test(entry("bx"))).isFalse();
        assertThatThrownBy(() -> NameFilters.of("a[]b", null)).hasMessageContaining("empty");
    }

    @Test
    void regexMustMatchTheWholeNameAndCombinesWithGlob() {
        Predicate<Entry> both = NameFilters.of("*.csv", "order-\\d+\\.csv");
        assertThat(both.test(entry("order-12.csv"))).isTrue();
        assertThat(both.test(entry("xorder-12.csv"))).isFalse();
        assertThat(NameFilters.of(null, null).test(entry("anything"))).isTrue();
    }

    @Test
    void invalidPatternsFailLoudly() {
        assertThatThrownBy(() -> NameFilters.of("a{b", null)).isInstanceOf(FtpConnectorException.class);
        assertThatThrownBy(() -> NameFilters.of("a[b", null)).isInstanceOf(FtpConnectorException.class);
        assertThatThrownBy(() -> NameFilters.of(null, "(")).hasMessageContaining("not a valid regular expression");
    }

    private static final class NameFiltersHolder {
        static Predicate<Entry> of(String glob) {
            return NameFilters.of(glob, null);
        }
    }
}
